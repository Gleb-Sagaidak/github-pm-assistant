package cz.cvut.pmassistant.agent.persistence;

public enum RunStatus {
	/** Accepted, waiting for a worker to start the loop. */
	QUEUED,
	RUNNING,
	COMPLETED,
	FAILED
}
