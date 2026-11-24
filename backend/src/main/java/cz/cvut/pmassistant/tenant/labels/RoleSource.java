package cz.cvut.pmassistant.tenant.labels;

/** Who decided the role of a label. */
public enum RoleSource {

	/** A model suggested it; it counts only after the team lead confirms the roles. */
	LLM,

	/** The team lead set it. */
	USER,

	/** Seeded for development from a file. */
	DEV_SEED
}
