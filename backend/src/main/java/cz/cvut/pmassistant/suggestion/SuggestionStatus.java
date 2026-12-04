package cz.cvut.pmassistant.suggestion;

/**
 * Where a suggestion is in its life. {@code PENDING} becomes {@code APPROVED} or {@code REJECTED} by a person's
 * decision; an approved suggestion becomes {@code APPLIED} when every action went through, or {@code FAILED} when
 * the issue changed meanwhile or GitHub refused. The last three are final.
 */
public enum SuggestionStatus {
	PENDING,
	APPROVED,
	REJECTED,
	APPLIED,
	FAILED
}
