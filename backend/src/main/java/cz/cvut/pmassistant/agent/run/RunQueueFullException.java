package cz.cvut.pmassistant.agent.run;

/** Too many runs are waiting for a worker; the run that was queued has been marked as failed. The answer is 503. */
public class RunQueueFullException extends RuntimeException {

	public RunQueueFullException() {
		super("Too many runs are waiting, try again in a few minutes");
	}
}
