package cz.cvut.pmassistant.agent.run;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.agent.quota.RunQuotaService.Rejection;
import cz.cvut.pmassistant.github.http.GitHubApiException;

/**
 * The answers for a run that cannot be started or a model call that gave nothing. Unknown workspaces, repositories
 * and runs are 404 through the tenant handler.
 */
@RestControllerAdvice(assignableTypes = { AgentRunController.class, SuggestRolesController.class })
class AgentRunExceptionHandler {

	/** 429 when the workspace has used its share, 409 when its GitHub installation is gone. */
	@ExceptionHandler(RunRejectedException.class)
	ProblemDetail rejected(RunRejectedException e) {
		HttpStatus status = e.rejection() == Rejection.INSTALLATION_UNAVAILABLE ? HttpStatus.CONFLICT
				: HttpStatus.TOO_MANY_REQUESTS;
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(status, e.getMessage());
		problem.setProperty("reason", e.rejection().name());
		return problem;
	}

	@ExceptionHandler(IssueNotTriageableException.class)
	ProblemDetail notTriageable(IssueNotTriageableException e) {
		HttpStatus status = e.reason() == IssueNotTriageableException.Reason.NOT_FOUND ? HttpStatus.NOT_FOUND
				: HttpStatus.BAD_REQUEST;
		return ProblemDetail.forStatusAndDetail(status, e.getMessage());
	}

	@ExceptionHandler(RunQueueFullException.class)
	ProblemDetail queueFull(RunQueueFullException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.SERVICE_UNAVAILABLE, e.getMessage());
	}

	@ExceptionHandler(SuggestRolesService.NoLabelsException.class)
	ProblemDetail noLabels(SuggestRolesService.NoLabelsException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.CONFLICT, e.getMessage());
	}

	/** The model is the upstream here: 502, with the run to look at and why it failed. */
	@ExceptionHandler(RoleSuggestionFailedException.class)
	ProblemDetail suggestionFailed(RoleSuggestionFailedException e) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, e.getMessage());
		problem.setProperty("reason", e.reason().name());
		problem.setProperty("runId", e.runId().toString());
		return problem;
	}

	/** GitHub could not be asked for the labels or the issue: nothing was started, and the request may be repeated. */
	@ExceptionHandler(GitHubApiException.class)
	ProblemDetail gitHubFailed(GitHubApiException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "GitHub could not be reached: " + e.getMessage());
	}
}
