package com.projectanalyser.chat;

import com.projectanalyser.common.error.BadRequestException;
import com.projectanalyser.common.error.ConflictException;
import com.projectanalyser.common.error.NotFoundException;
import com.projectanalyser.llm.ClaudeClient;
import com.projectanalyser.llm.ToolLoopRequest;
import com.projectanalyser.llm.ToolLoopResult;
import com.projectanalyser.llm.ToolLoopSink;
import com.projectanalyser.llm.UsageLedger;
import com.projectanalyser.repository.RepoStatus;
import com.projectanalyser.repository.RepositoryService;
import com.projectanalyser.repository.SourceRepository;
import com.projectanalyser.retrieval.RetrievalResult;
import com.projectanalyser.retrieval.RetrievalService;
import com.projectanalyser.tools.ToolContext;
import com.projectanalyser.tools.ToolInvocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns a question into a persisted, cited answer.
 *
 * Pipeline: authorise -> retrieve -> tool loop -> extract citations -> persist.
 *
 * Deliberately not transactional. It runs for tens of seconds while streaming to
 * a browser, and holding a transaction open across that would pin a connection
 * for the whole conversation. Each write commits on its own, which also means an
 * answer that fails halfway still leaves the question in the transcript and the
 * spend in the ledger - both of which are true, and both of which would be lost
 * by a rollback.
 */
@Service
public class ChatService {

    private static final Logger log = LoggerFactory.getLogger(ChatService.class);

    private static final int TITLE_LENGTH = 70;

    private final RepositoryService repositories;
    private final RetrievalService retrieval;
    private final ClaudeClient claude;
    private final ChatStore store;
    private final CitationExtractor citations;
    private final UsageLedger ledger;
    private final ChatProperties properties;

    public ChatService(RepositoryService repositories,
                       RetrievalService retrieval,
                       ClaudeClient claude,
                       ChatStore store,
                       CitationExtractor citations,
                       UsageLedger ledger,
                       ChatProperties properties) {
        this.repositories = repositories;
        this.retrieval = retrieval;
        this.claude = claude;
        this.store = store;
        this.citations = citations;
        this.ledger = ledger;
        this.properties = properties;
    }

    /* -------------------------------------------------------- conversations */

    public List<Conversation> conversations(long userId, long repositoryId) {
        repositories.require(userId, repositoryId);
        return store.listForRepository(repositoryId, userId);
    }

    public Conversation startConversation(long userId, long repositoryId, String title) {
        repositories.require(userId, repositoryId);
        return store.createConversation(repositoryId, userId, titleFrom(title));
    }

    public List<StoredMessage> transcript(long userId, long conversationId) {
        require(userId, conversationId);
        return store.messages(conversationId);
    }

    public void deleteConversation(long userId, long conversationId) {
        require(userId, conversationId);
        store.delete(conversationId, userId);
    }

    /* ------------------------------------------------------------- the ask */

    /**
     * @param conversationId an existing conversation, or null to start one
     * @param sink           receives deltas and tool events as they happen
     */
    public ChatAnswer ask(long userId, long repositoryId, Long conversationId,
                          String question, ToolLoopSink sink) {

        SourceRepository repository = repositories.require(userId, repositoryId);
        String cleaned = validate(question);
        requireIndexed(repository);

        // Checked here as well as inside the tool loop, so a user who is out of
        // budget gets a clean refusal instead of a question in their transcript
        // followed by an apology for a call that never happened. The loop keeps
        // its own check because it is the thing that actually spends the money.
        ledger.requireBudget(userId);

        Conversation conversation = conversationId == null
                ? store.createConversation(repositoryId, userId, titleFrom(cleaned))
                : requireForRepository(userId, conversationId, repositoryId);

        // History is read before the new question is stored, so the question does
        // not appear twice - once as history and once as the live turn.
        List<ToolLoopRequest.ConversationTurn> history =
                historyFor(conversation.id(), properties.historyTurns());

        store.append(conversation.id(), "user", cleaned, List.of(), List.of(), null);

        RetrievalResult retrieved =
                retrieval.retrieve(repositoryId, cleaned, properties.seedChunks());
        log.debug("Seeded {} chunks ({} tokens) for conversation {}",
                retrieved.chunks().size(), retrieved.estimatedTokens(), conversation.id());

        ToolLoopRequest request = new ToolLoopRequest(
                "chat",
                userId,
                new ToolContext(repositoryId, repository.getFullName()),
                SystemPrompt.INSTRUCTIONS,
                SystemPrompt.repositoryBlock(repository.getFullName(), repository.getRepoMap()),
                history,
                SystemPrompt.userMessage(cleaned, retrieved),
                properties.maxToolIterations(),
                properties.maxLoopTokens());

        ToolLoopResult result;
        try {
            result = claude.runToolLoop(request, sink);
        } catch (RuntimeException ex) {
            // The question is already in the transcript and any completed API call
            // is already in the ledger. Recording the failure as the reply keeps
            // the conversation coherent on reload rather than leaving a question
            // that appears to have been ignored.
            store.append(conversation.id(), "assistant",
                    "This answer could not be completed: " + describe(ex),
                    List.of(), List.of(), null);
            store.touch(conversation.id());
            throw ex;
        }

        List<Citation> extracted = citations.extract(
                repositoryId, result.answer(), citationsFrom(result.trace()));

        String content = result.answer().isBlank()
                ? "I was not able to produce an answer for that question."
                : withTruncationNote(result);

        StoredMessage saved = store.append(conversation.id(), "assistant", content,
                result.trace(), extracted, result.costUsd());
        store.touch(conversation.id());

        return new ChatAnswer(conversation.id(), saved.id(), content, extracted, result.trace(),
                result.costUsd(), result.usage(), result.cacheHit(), result.truncated(),
                result.stopReason(), result.iterations());
    }

    /* ---------------------------------------------------------------- guts */

    /**
     * Says so in the answer when the loop was cut short.
     *
     * An answer written after hitting a ceiling is a partial answer, and the
     * model has no way to know it was cut off - it simply stops being given
     * tools. Silently presenting that as a complete answer is the dishonest
     * option; one sentence at the bottom is the honest one.
     */
    private static String withTruncationNote(ToolLoopResult result) {
        if (!result.truncated()) {
            return result.answer();
        }
        return result.answer()
                + "\n\n---\n*This answer stopped at the investigation limit of "
                + result.iterations() + " steps, so it may be incomplete. "
                + "Ask a narrower question to go deeper.*";
    }

    private String validate(String question) {
        if (question == null || question.isBlank()) {
            throw new BadRequestException("Ask a question.");
        }
        String cleaned = question.strip();
        if (cleaned.length() > properties.maxQuestionChars()) {
            throw new BadRequestException(
                    "That question is too long - keep it under " + properties.maxQuestionChars() + " characters.");
        }
        return cleaned;
    }

    private static void requireIndexed(SourceRepository repository) {
        if (repository.getStatus() == RepoStatus.READY) {
            return;
        }
        // 409 rather than 404: the repository exists and the request is well
        // formed, it simply is not answerable yet - which is a wait, not a fix.
        throw new ConflictException(repository.getStatus() == RepoStatus.FAILED
                ? "Indexing failed for this repository, so there is nothing to search. Re-index it and try again."
                : "This repository is still being indexed (" + repository.getStatus() + "). "
                        + "Chat becomes available when indexing finishes.");
    }

    private Conversation require(long userId, long conversationId) {
        return store.find(conversationId, userId)
                .orElseThrow(() -> new NotFoundException("No conversation with id " + conversationId));
    }

    private Conversation requireForRepository(long userId, long conversationId, long repositoryId) {
        Conversation conversation = require(userId, conversationId);
        if (conversation.repositoryId() != repositoryId) {
            throw new BadRequestException("That conversation belongs to a different repository.");
        }
        return conversation;
    }

    /**
     * Replays prior turns, keeping strict user/assistant alternation.
     *
     * A failed answer leaves a user message with no reply, so the stored sequence
     * is not always alternating. Sending it as-is risks a 400 from the API and
     * loses the whole conversation; dropping the odd turn out costs one message
     * of context. The trailing entry is also forced to be an assistant turn, as
     * the live question is appended after this.
     */
    private List<ToolLoopRequest.ConversationTurn> historyFor(long conversationId, int limit) {
        List<StoredMessage> recent = store.recentMessages(conversationId, limit);
        List<ToolLoopRequest.ConversationTurn> turns = new ArrayList<>(recent.size());

        boolean expectUser = true;
        for (StoredMessage message : recent) {
            if (message.content() == null || message.content().isBlank()) {
                continue;
            }
            if (message.fromUser() != expectUser) {
                continue;
            }
            turns.add(new ToolLoopRequest.ConversationTurn(message.fromUser(), message.content()));
            expectUser = !expectUser;
        }
        if (!turns.isEmpty() && turns.getLast().fromUser()) {
            turns.removeLast();
        }
        return turns;
    }

    private static List<String> citationsFrom(List<ToolInvocation> trace) {
        return trace.stream()
                .flatMap(invocation -> invocation.citations().stream())
                .distinct()
                .toList();
    }

    private static String titleFrom(String question) {
        if (question == null || question.isBlank()) {
            return "New conversation";
        }
        String cleaned = question.strip().replaceAll("\\s+", " ");
        return cleaned.length() <= TITLE_LENGTH ? cleaned : cleaned.substring(0, TITLE_LENGTH - 1) + "…";
    }

    private static String describe(RuntimeException ex) {
        String message = ex.getMessage();
        return message == null || message.isBlank() ? ex.getClass().getSimpleName() : message;
    }
}
