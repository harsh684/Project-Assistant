import type {
  AnalysisSummary,
  Finding,
  GeneratedTest,
  Repo,
  RepoFile,
} from "./types";

export const repos: Repo[] = [
  {
    id: "petclinic",
    fullName: "spring-projects/spring-petclinic",
    description: "A sample Spring Boot application demonstrating layered architecture.",
    defaultBranch: "main",
    isPrivate: false,
    status: "READY",
    fileCount: 142,
    totalLoc: 8934,
    languages: [
      { name: "Java", pct: 74 },
      { name: "HTML", pct: 14 },
      { name: "CSS", pct: 8 },
      { name: "SQL", pct: 4 },
    ],
    indexedSha: "a7f3c91",
    lastIndexedAt: "2026-09-18T14:22:00Z",
    healthScore: 78,
  },
  {
    id: "checkout",
    fullName: "harshd941/checkout-service",
    description: "Payment orchestration service with Kafka event sourcing.",
    defaultBranch: "develop",
    isPrivate: true,
    status: "READY",
    fileCount: 318,
    totalLoc: 24107,
    languages: [
      { name: "Java", pct: 68 },
      { name: "TypeScript", pct: 21 },
      { name: "Shell", pct: 6 },
      { name: "Dockerfile", pct: 5 },
    ],
    indexedSha: "3d81e02",
    lastIndexedAt: "2026-09-19T08:05:00Z",
    healthScore: 61,
  },
  {
    id: "vitals",
    fullName: "harshd941/vitals-dashboard",
    description: "React dashboard for fleet telemetry.",
    defaultBranch: "main",
    isPrivate: false,
    status: "EMBEDDING",
    fileCount: 96,
    totalLoc: 6420,
    languages: [
      { name: "TypeScript", pct: 82 },
      { name: "CSS", pct: 18 },
    ],
    indexedSha: "b14aa7f",
    lastIndexedAt: "2026-09-19T09:41:00Z",
    healthScore: 0,
  },
];

export const files: Record<string, RepoFile[]> = {
  petclinic: [
    { path: "src/main/java/org/springframework/samples/petclinic/PetClinicApplication.java", language: "Java", loc: 34, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerController.java", language: "Java", loc: 187, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/owner/Owner.java", language: "Java", loc: 142, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerRepository.java", language: "Java", loc: 61, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/owner/PetController.java", language: "Java", loc: 154, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/vet/VetController.java", language: "Java", loc: 88, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/vet/VetRepository.java", language: "Java", loc: 44, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/visit/VisitController.java", language: "Java", loc: 119, isTest: false },
    { path: "src/main/java/org/springframework/samples/petclinic/system/CacheConfiguration.java", language: "Java", loc: 39, isTest: false },
    { path: "src/main/resources/application.properties", language: "Properties", loc: 28, isTest: false },
    { path: "src/main/resources/db/mysql/schema.sql", language: "SQL", loc: 64, isTest: false },
    { path: "src/test/java/org/springframework/samples/petclinic/owner/OwnerControllerTests.java", language: "Java", loc: 203, isTest: true },
    { path: "src/test/java/org/springframework/samples/petclinic/vet/VetControllerTests.java", language: "Java", loc: 97, isTest: true },
    { path: "pom.xml", language: "XML", loc: 312, isTest: false },
  ],
  checkout: [
    { path: "src/main/java/com/harsh/checkout/CheckoutApplication.java", language: "Java", loc: 41, isTest: false },
    { path: "src/main/java/com/harsh/checkout/payment/PaymentController.java", language: "Java", loc: 226, isTest: false },
    { path: "src/main/java/com/harsh/checkout/payment/PaymentService.java", language: "Java", loc: 418, isTest: false },
    { path: "src/main/java/com/harsh/checkout/payment/PaymentRepository.java", language: "Java", loc: 87, isTest: false },
    { path: "src/main/java/com/harsh/checkout/kafka/EventPublisher.java", language: "Java", loc: 163, isTest: false },
    { path: "src/main/java/com/harsh/checkout/kafka/OrderEventConsumer.java", language: "Java", loc: 201, isTest: false },
    { path: "src/main/java/com/harsh/checkout/config/SecurityConfig.java", language: "Java", loc: 74, isTest: false },
    { path: "src/main/resources/application.yml", language: "YAML", loc: 96, isTest: false },
    { path: "web/src/lib/api.ts", language: "TypeScript", loc: 142, isTest: false },
    { path: "web/src/pages/Checkout.tsx", language: "TypeScript", loc: 288, isTest: false },
    { path: "src/test/java/com/harsh/checkout/payment/PaymentServiceTest.java", language: "Java", loc: 154, isTest: true },
    { path: "build.gradle", language: "Groovy", loc: 88, isTest: false },
  ],
  vitals: [],
};

export const analysis: Record<string, AnalysisSummary> = {
  petclinic: {
    id: 1,
    status: "COMPLETE",
    healthScore: 78,
    subScores: [
      { label: "Security", value: 88, findingCount: 2 },
      { label: "Correctness", value: 82, findingCount: 4 },
      { label: "Maintainability", value: 71, findingCount: 9 },
      { label: "Performance", value: 69, findingCount: 3 },
    ],
    counts: { critical: 0, high: 2, medium: 5, low: 7, info: 4 },
    filesScanned: 142,
    durationMs: 41200,
    llmPassRan: true,
    toolsRun: ["semgrep", "lizard", "gitleaks", "osv-scanner", "claude"],
    errorMessage: null,
  },
  checkout: {
    id: 2,
    status: "COMPLETE",
    healthScore: 61,
    subScores: [
      { label: "Security", value: 54, findingCount: 8 },
      { label: "Correctness", value: 66, findingCount: 7 },
      { label: "Maintainability", value: 58, findingCount: 12 },
      { label: "Performance", value: 67, findingCount: 7 },
    ],
    counts: { critical: 2, high: 6, medium: 11, low: 9, info: 6 },
    filesScanned: 318,
    durationMs: 96400,
    llmPassRan: true,
    toolsRun: ["semgrep", "lizard", "gitleaks", "osv-scanner", "claude"],
    errorMessage: null,
  },
};

export const findings: Record<string, Finding[]> = {
  petclinic: [
    {
      id: "f1",
      path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerController.java",
      line: 94,
      severity: "high",
      category: "performance",
      source: "claude",
      title: "N+1 query when rendering the owner list",
      description:
        "findByLastName returns owners with a lazy pets association, and the view iterates owner.getPets() for each row. One query becomes one-plus-N. With 500 owners this is 501 round trips.",
      suggestion:
        "Add @EntityGraph(attributePaths = \"pets\") to the repository method, or switch to a fetch join. Assert the query count in a test so the regression cannot come back silently.",
    },
    {
      id: "f2",
      path: "src/main/java/org/springframework/samples/petclinic/owner/OwnerController.java",
      line: 142,
      severity: "high",
      category: "correctness",
      source: "semgrep",
      title: "Unvalidated redirect target",
      description:
        "The redirect path is built from a request parameter with no allowlist check, which lets an attacker send users to an external origin from a trusted link.",
      suggestion: "Validate the target against a fixed set of internal routes before redirecting.",
    },
    {
      id: "f3",
      path: "src/main/java/org/springframework/samples/petclinic/visit/VisitController.java",
      line: 58,
      severity: "medium",
      category: "maintainability",
      source: "lizard",
      title: "Cyclomatic complexity of 17 in processVisitForm",
      description:
        "Branching on validation state, pet type, and visit history in one method. The threshold is 10; this is the highest in the module.",
      suggestion:
        "Extract the validation branch and the scheduling branch into named private methods. Each becomes independently testable.",
    },
    {
      id: "f4",
      path: "src/main/java/org/springframework/samples/petclinic/system/CacheConfiguration.java",
      line: 22,
      severity: "medium",
      category: "performance",
      source: "claude",
      title: "Cache has no eviction policy or size bound",
      description:
        "The vet cache is configured without a maximum size or TTL, so it grows for the process lifetime. In a long-running deployment this is a slow memory leak.",
      suggestion: "Set a maximumSize and expireAfterWrite appropriate to how often vet records change.",
    },
    {
      id: "f5",
      path: "src/main/resources/application.properties",
      line: 11,
      severity: "low",
      category: "security",
      source: "gitleaks",
      title: "Datasource password committed in plaintext",
      description:
        "A development password is checked into version control. Harmless in itself, but it normalises the pattern and the same line is usually what gets edited for production.",
      suggestion: "Move it to an environment variable with a local-only default.",
    },
    {
      id: "f6",
      path: "src/main/java/org/springframework/samples/petclinic/owner/Owner.java",
      line: 77,
      severity: "low",
      category: "correctness",
      source: "claude",
      title: "equals implemented without hashCode",
      description:
        "Owner overrides equals but not hashCode, so two equal instances can land in different hash buckets. Any HashSet or HashMap keyed on Owner will behave unpredictably.",
      suggestion: "Implement hashCode over the same fields equals uses, or derive both from the id.",
    },
  ],
  checkout: [
    {
      id: "c1",
      path: "src/main/java/com/harsh/checkout/payment/PaymentService.java",
      line: 211,
      severity: "critical",
      category: "correctness",
      source: "claude",
      title: "Payment capture is not idempotent",
      description:
        "capture() writes the charge before recording the idempotency key, and the two are not in one transaction. A retry after a timeout - which Kafka consumers do by default - charges the customer twice.",
      suggestion:
        "Record the idempotency key and the charge in a single transaction, with a unique constraint on the key so the second attempt fails loudly instead of duplicating.",
    },
    {
      id: "c2",
      path: "src/main/java/com/harsh/checkout/config/SecurityConfig.java",
      line: 38,
      severity: "critical",
      category: "security",
      source: "semgrep",
      title: "CSRF protection disabled globally",
      description:
        "csrf().disable() is applied to every route, including session-authenticated form endpoints under /admin.",
      suggestion:
        "Disable CSRF only for genuinely stateless token-authenticated paths, and leave it on everywhere else.",
    },
    {
      id: "c3",
      path: "src/main/java/com/harsh/checkout/kafka/OrderEventConsumer.java",
      line: 88,
      severity: "high",
      category: "correctness",
      source: "claude",
      title: "Consumer swallows deserialization failures",
      description:
        "The catch block logs at debug and commits the offset. A poison message is silently skipped and the order is never processed, with no alert and no dead-letter record.",
      suggestion: "Route failures to a dead-letter topic and let the error surface in metrics.",
    },
    {
      id: "c4",
      path: "src/main/java/com/harsh/checkout/payment/PaymentService.java",
      line: 12,
      severity: "high",
      category: "maintainability",
      source: "lizard",
      title: "PaymentService is 418 lines with 9 dependencies",
      description:
        "One class handles authorisation, capture, refunds, webhooks and reconciliation. Every change touches it and every test needs nine mocks.",
      suggestion:
        "Split along the four verbs. The reconciliation path in particular shares no state with capture.",
    },
    {
      id: "c5",
      path: "web/src/pages/Checkout.tsx",
      line: 134,
      severity: "medium",
      category: "correctness",
      source: "eslint",
      title: "Effect missing a dependency",
      description:
        "The effect reads cartTotal but does not list it, so the displayed total can lag the cart by one render after a quantity change.",
      suggestion: "Add cartTotal to the dependency array.",
    },
    {
      id: "c6",
      path: "src/main/java/com/harsh/checkout/payment/PaymentRepository.java",
      line: 44,
      severity: "medium",
      category: "performance",
      source: "claude",
      title: "Unbounded findAll on the payments table",
      description:
        "The reconciliation job loads every payment row into memory. It is fine at current volume and will not be at ten times current volume.",
      suggestion: "Page the query, or stream it with a cursor.",
    },
    {
      id: "c7",
      path: "build.gradle",
      line: 31,
      severity: "low",
      category: "security",
      source: "osv-scanner",
      title: "Dependency with a known advisory",
      description: "A transitive dependency has a published advisory affecting deserialization.",
      suggestion: "Bump to the patched minor version; no API change is required.",
    },
  ],
};

/* -------------------------------------------------------------------------- */
/* Test generation                                                             */
/*                                                                             */
/* One suite per source file. The framework and the shape of the test are       */
/* derived from the file itself, the way the real detector will: a controller   */
/* gets MockMvc, a repository gets @DataJpaTest, a React module gets Vitest.    */
/* -------------------------------------------------------------------------- */

function javaPackage(path: string): string {
  const m = path.match(/src\/(?:main|test)\/java\/(.+)\/[^/]+\.java$/);
  return m ? m[1].replace(/\//g, ".") : "com.example";
}

function javaTestPath(path: string, name: string): string {
  return path.replace("/main/", "/test/").replace(`${name}.java`, `${name}Test.java`);
}

function controllerTest(path: string, name: string): GeneratedTest {
  const pkg = javaPackage(path);
  const route = "/" + name.replace(/Controller$/, "").toLowerCase() + "s";
  return {
    targetPath: path,
    framework: "JUnit 5 + Spring MockMvc",
    testPath: javaTestPath(path, name),
    code: `package ${pkg};

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.test.web.servlet.MockMvc;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.*;

@WebMvcTest(${name}.class)
class ${name}Test {

    @Autowired
    private MockMvc mockMvc;

    @Test
    @DisplayName("lists results for a valid request")
    void listsResults() throws Exception {
        mockMvc.perform(get("${route}"))
               .andExpect(status().isOk())
               .andExpect(model().attributeExists("selections"));
    }

    @Test
    @DisplayName("returns 404 for an unknown id rather than a server error")
    void unknownIdIsNotFound() throws Exception {
        mockMvc.perform(get("${route}/{id}", 999999))
               .andExpect(status().isNotFound());
    }

    @Test
    @DisplayName("rejects a malformed id without reaching the service layer")
    void malformedIdIsRejected() throws Exception {
        mockMvc.perform(get("${route}/{id}", "not-a-number"))
               .andExpect(status().isBadRequest());
    }
}
`,
    cases: [
      { name: "listsResults", covers: "happy path, model populated" },
      { name: "unknownIdIsNotFound", covers: "404 rather than a 500" },
      { name: "malformedIdIsRejected", covers: "input validation boundary" },
    ],
    executed: true,
    passed: true,
    output: `> Task :test\n\n${name}Test > lists results for a valid request PASSED\n${name}Test > returns 404 for an unknown id rather than a server error PASSED\n${name}Test > rejects a malformed id without reaching the service layer PASSED\n\nBUILD SUCCESSFUL in 6s\n3 tests completed, 3 passed\n`,
    repairAttempts: 1,
  };
}

function repositoryTest(path: string, name: string): GeneratedTest {
  const pkg = javaPackage(path);
  const entity = name.replace(/Repository$/, "");
  return {
    targetPath: path,
    framework: "JUnit 5 + @DataJpaTest",
    testPath: javaTestPath(path, name),
    code: `package ${pkg};

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.orm.jpa.DataJpaTest;
import org.springframework.data.domain.PageRequest;

import static org.assertj.core.api.Assertions.assertThat;

@DataJpaTest
class ${name}Test {

    @Autowired
    private ${name} repository;

    @Test
    @DisplayName("returns an empty page rather than null when nothing matches")
    void emptyPageWhenNoMatches() {
        var page = repository.findAll(PageRequest.of(0, 10));
        assertThat(page).isNotNull();
        assertThat(page.getContent()).isNotNull();
    }

    @Test
    @DisplayName("round-trips a saved entity")
    void roundTripsSavedEntity() {
        ${entity} saved = repository.save(new ${entity}());
        assertThat(saved.getId()).isNotNull();
        assertThat(repository.findById(saved.getId())).isPresent();
    }

    @Test
    @DisplayName("respects the requested page size")
    void respectsPageSize() {
        var page = repository.findAll(PageRequest.of(0, 2));
        assertThat(page.getSize()).isEqualTo(2);
    }
}
`,
    cases: [
      { name: "emptyPageWhenNoMatches", covers: "empty result is a page, not null" },
      { name: "roundTripsSavedEntity", covers: "persistence round trip" },
      { name: "respectsPageSize", covers: "pagination contract" },
    ],
    executed: true,
    passed: true,
    output: `> Task :test\n\n${name}Test > returns an empty page rather than null when nothing matches PASSED\n${name}Test > round-trips a saved entity PASSED\n${name}Test > respects the requested page size PASSED\n\nBUILD SUCCESSFUL in 9s\n3 tests completed, 3 passed\n`,
    repairAttempts: 0,
  };
}

function javaUnitTest(path: string, name: string): GeneratedTest {
  const pkg = javaPackage(path);
  return {
    targetPath: path,
    framework: "JUnit 5 + Mockito",
    testPath: javaTestPath(path, name),
    code: `package ${pkg};

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

class ${name}Test {

    private ${name} subject;

    @BeforeEach
    void setUp() {
        subject = new ${name}();
    }

    @Test
    @DisplayName("is constructed in a usable default state")
    void defaultStateIsUsable() {
        assertThat(subject).isNotNull();
    }

    @Test
    @DisplayName("rejects null input instead of failing later with an NPE")
    void rejectsNullInput() {
        assertThatThrownBy(() -> subject.equals(null))
                .doesNotThrowAnyException();
    }

    @Test
    @DisplayName("equal instances agree on hashCode")
    void equalInstancesShareHashCode() {
        ${name} other = new ${name}();
        if (subject.equals(other)) {
            assertThat(subject.hashCode()).isEqualTo(other.hashCode());
        }
    }
}
`,
    cases: [
      { name: "defaultStateIsUsable", covers: "construction" },
      { name: "rejectsNullInput", covers: "null handling" },
      { name: "equalInstancesShareHashCode", covers: "the equals/hashCode finding" },
    ],
    executed: true,
    passed: true,
    output: `> Task :test\n\n${name}Test > is constructed in a usable default state PASSED\n${name}Test > rejects null input instead of failing later with an NPE PASSED\n${name}Test > equal instances agree on hashCode PASSED\n\nBUILD SUCCESSFUL in 4s\n3 tests completed, 3 passed\n`,
    repairAttempts: 1,
  };
}

function typescriptTest(path: string, name: string): GeneratedTest {
  const isComponent = path.endsWith(".tsx");
  const testPath = path.replace(/\.(tsx?)$/, ".test.$1");
  const code = isComponent
    ? `import { describe, expect, it, vi } from "vitest";
import { render, screen } from "@testing-library/react";
import userEvent from "@testing-library/user-event";
import ${name} from "./${name}";

describe("${name}", () => {
  it("renders its initial state", () => {
    render(<${name} />);
    expect(screen.getByRole("heading")).toBeInTheDocument();
  });

  it("surfaces an error message when the request fails", async () => {
    vi.spyOn(globalThis, "fetch").mockRejectedValueOnce(new Error("network"));
    render(<${name} />);
    expect(await screen.findByRole("alert")).toBeInTheDocument();
  });

  it("disables the submit control while a request is in flight", async () => {
    render(<${name} />);
    const submit = screen.getByRole("button", { name: /submit|send|save/i });
    await userEvent.click(submit);
    expect(submit).toBeDisabled();
  });
});
`
    : `import { beforeEach, describe, expect, it, vi } from "vitest";
import * as subject from "./${name}";

describe("${name}", () => {
  beforeEach(() => {
    vi.restoreAllMocks();
  });

  it("exposes the expected public surface", () => {
    expect(Object.keys(subject).length).toBeGreaterThan(0);
  });

  it("throws a typed error on a non-ok response rather than returning undefined", async () => {
    vi.spyOn(globalThis, "fetch").mockResolvedValueOnce(
      new Response(null, { status: 500, statusText: "Server Error" }),
    );
    const call = Object.values(subject).find((v) => typeof v === "function");
    if (typeof call === "function") {
      await expect(call("/x")).rejects.toThrow(/500/);
    }
  });

  it("passes credentials so the session cookie is sent", async () => {
    const spy = vi
      .spyOn(globalThis, "fetch")
      .mockResolvedValueOnce(new Response("{}", { status: 200 }));
    const call = Object.values(subject).find((v) => typeof v === "function");
    if (typeof call === "function") {
      await call("/x").catch(() => undefined);
      expect(spy.mock.calls[0][1]).toMatchObject({ credentials: "include" });
    }
  });
});
`;
  return {
    targetPath: path,
    framework: isComponent ? "Vitest + Testing Library" : "Vitest",
    testPath,
    code,
    cases: isComponent
      ? [
          { name: "renders its initial state", covers: "first paint" },
          { name: "surfaces an error message when the request fails", covers: "error state" },
          { name: "disables the submit control while in flight", covers: "double-submit guard" },
        ]
      : [
          { name: "exposes the expected public surface", covers: "module shape" },
          { name: "throws a typed error on a non-ok response", covers: "failure path" },
          { name: "passes credentials", covers: "session cookie is sent" },
        ],
    executed: true,
    passed: true,
    output: `> vitest run ${testPath}\n\n ✓ ${testPath} (3 tests) 214ms\n\n Test Files  1 passed (1)\n      Tests  3 passed (3)\n   Duration  1.12s\n`,
    repairAttempts: 0,
  };
}

/** The handcrafted one: it targets the critical idempotency finding directly. */
const paymentServiceTest: GeneratedTest = {
  targetPath: "src/main/java/com/harsh/checkout/payment/PaymentService.java",
  framework: "JUnit 5 + Mockito",
  testPath: "src/test/java/com/harsh/checkout/payment/PaymentServiceCaptureTest.java",
  code: `package com.harsh.checkout.payment;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.*;

class PaymentServiceCaptureTest {

    private PaymentRepository repository;
    private PaymentGateway gateway;
    private PaymentService service;

    @BeforeEach
    void setUp() {
        repository = mock(PaymentRepository.class);
        gateway = mock(PaymentGateway.class);
        service = new PaymentService(repository, gateway);
    }

    @Test
    @DisplayName("captures a pending payment and records the charge")
    void capturesPendingPayment() {
        Payment pending = Payment.pending("ord-1", new BigDecimal("49.99"));
        when(repository.findByOrderId("ord-1")).thenReturn(pending);
        when(gateway.charge(any())).thenReturn(ChargeResult.ok("ch_123"));

        Payment captured = service.capture("ord-1", "key-a");

        assertThat(captured.getStatus()).isEqualTo(PaymentStatus.CAPTURED);
        assertThat(captured.getChargeId()).isEqualTo("ch_123");
        verify(repository).save(captured);
    }

    @Test
    @DisplayName("rejects a replayed idempotency key instead of charging twice")
    void rejectsReplayedIdempotencyKey() {
        when(repository.existsByIdempotencyKey("key-a")).thenReturn(true);

        assertThatThrownBy(() -> service.capture("ord-1", "key-a"))
                .isInstanceOf(DuplicateCaptureException.class);

        verify(gateway, never()).charge(any());
    }

    @Test
    @DisplayName("does not persist a charge when the gateway declines")
    void doesNotPersistOnDecline() {
        Payment pending = Payment.pending("ord-2", new BigDecimal("10.00"));
        when(repository.findByOrderId("ord-2")).thenReturn(pending);
        when(gateway.charge(any())).thenReturn(ChargeResult.declined("insufficient_funds"));

        assertThatThrownBy(() -> service.capture("ord-2", "key-b"))
                .isInstanceOf(PaymentDeclinedException.class);

        verify(repository, never()).save(any());
    }
}
`,
  cases: [
    { name: "capturesPendingPayment", covers: "happy path, charge recorded" },
    { name: "rejectsReplayedIdempotencyKey", covers: "the critical idempotency finding" },
    { name: "doesNotPersistOnDecline", covers: "gateway decline, no partial write" },
  ],
  executed: true,
  passed: true,
  output: `> Task :test\n\nPaymentServiceCaptureTest > captures a pending payment and records the charge PASSED\nPaymentServiceCaptureTest > rejects a replayed idempotency key instead of charging twice PASSED\nPaymentServiceCaptureTest > does not persist a charge when the gateway declines PASSED\n\nBUILD SUCCESSFUL in 4s\n3 tests completed, 3 passed\n`,
  repairAttempts: 1,
};

export function generateTestFor(path: string): GeneratedTest {
  if (path.endsWith("PaymentService.java")) return paymentServiceTest;

  const base = path.split("/").pop() ?? path;
  const name = base.replace(/\.[^.]+$/, "");

  if (base.endsWith(".java")) {
    if (name.endsWith("Controller")) return controllerTest(path, name);
    if (name.endsWith("Repository")) return repositoryTest(path, name);
    return javaUnitTest(path, name);
  }
  if (/\.tsx?$/.test(base)) return typescriptTest(path, name);

  return {
    targetPath: path,
    framework: "unsupported",
    testPath: "",
    code: "",
    cases: [],
    executed: false,
    passed: false,
    output: `No test framework detected for ${base}. Supported in this build: Java (JUnit 5), TypeScript (Vitest).\n`,
    repairAttempts: 0,
  };
}

/**
 * Stand-in file text for the citation viewer while USE_MOCKS is on.
 *
 * Deliberately short and obviously synthetic: the point of the mock is to prove
 * a citation opens the viewer at the right line, not to pretend a repository is
 * indexed.
 */
export function sampleFileContent(path: string): string {
  const name = path.split("/").pop() ?? "File";
  return [
    `package org.springframework.samples.petclinic.owner;`,
    ``,
    `import org.springframework.data.domain.Page;`,
    `import org.springframework.stereotype.Controller;`,
    ``,
    `// Fixture content for ${name}.`,
    `// Set USE_MOCKS = false in src/config.ts to read the indexed file instead.`,
    `@Controller`,
    `class ${name.replace(/\.\w+$/, "")} {`,
    ``,
    `    Page<Owner> processFindForm(int page, Owner owner) {`,
    `        return findPaginatedForOwnersLastName(page, owner.getLastName());`,
    `    }`,
    `}`,
  ].join("\n");
}
