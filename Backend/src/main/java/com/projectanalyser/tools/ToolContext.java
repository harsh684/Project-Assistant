package com.projectanalyser.tools;

/**
 * Everything a tool is allowed to know about who is asking.
 *
 * Deliberately minimal, and deliberately not carrying the user: a tool resolves
 * paths inside one repository and nothing else, so anything it does not need is
 * something that cannot leak through it. Authorisation happened before this
 * record was built - the repository id in it is one the caller already proved
 * they own.
 */
public record ToolContext(long repositoryId, String repositoryFullName) {}
