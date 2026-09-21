package com.projectanalyser.jobs;

/**
 * Handed to a handler so it can report progress without knowing how progress is
 * stored or broadcast.
 */
public interface JobContext {

    long jobId();

    Long repositoryId();

    /**
     * @param phase   a short human-readable stage name, shown in the UI
     * @param percent 0-100, clamped by the implementation
     */
    void progress(String phase, int percent);
}
