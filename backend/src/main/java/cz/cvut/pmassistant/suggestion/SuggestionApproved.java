package cz.cvut.pmassistant.suggestion;

import java.util.UUID;

import cz.cvut.pmassistant.tenant.WorkspaceRef;

/**
 * Published when a person has approved a suggestion, inside the transaction that stores the decision. Whoever
 * listens for it after the commit may carry out the suggestion; before the commit nothing may be written to GitHub.
 * The workspace travels with it, so the one who carries it out needs no request to know the installation and the
 * repositories.
 */
public record SuggestionApproved(UUID suggestionId, WorkspaceRef workspace) {
}
