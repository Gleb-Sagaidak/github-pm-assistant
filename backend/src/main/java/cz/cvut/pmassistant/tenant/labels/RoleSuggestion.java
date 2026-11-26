package cz.cvut.pmassistant.tenant.labels;

/**
 * A role a model suggests for a label, before the team lead has seen it. It is stored like any role, marked as
 * suggested by a model, and counts only once the team lead confirms the roles of the repository.
 *
 * @param name         the name of the label, as it is on GitHub
 * @param definition   what the label means; for categories and priorities
 * @param priorityRank 1 is the most urgent; for priorities only
 */
public record RoleSuggestion(String name, LabelRole role, String definition, Integer priorityRank) {
}
