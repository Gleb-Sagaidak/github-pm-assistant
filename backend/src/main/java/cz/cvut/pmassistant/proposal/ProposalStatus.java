package cz.cvut.pmassistant.proposal;

/**
 * Where a proposal is in its life. {@code PENDING} becomes {@code APPROVED} or {@code REJECTED} by a person's
 * decision; an approved proposal becomes {@code APPLIED} when every action went through, or {@code FAILED} when
 * the issue changed meanwhile or GitHub refused. The last three are final.
 */
public enum ProposalStatus {
	PENDING,
	APPROVED,
	REJECTED,
	APPLIED,
	FAILED
}
