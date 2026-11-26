package cz.cvut.pmassistant.agent.run;

import cz.cvut.pmassistant.agent.quota.RunQuotaService.Decision;
import cz.cvut.pmassistant.agent.quota.RunQuotaService.Rejection;

/**
 * The workspace may not start another run now: its token quota is used up, it has too many runs in progress, or
 * its GitHub installation is gone. The refusal has already been written to the audit log.
 */
public class RunRejectedException extends RuntimeException {

	private final Rejection rejection;

	public RunRejectedException(Decision decision) {
		super(decision.detail());
		this.rejection = decision.rejection();
	}

	public Rejection rejection() {
		return rejection;
	}
}
