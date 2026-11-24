package cz.cvut.pmassistant.tenant.web;

import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.tenant.WorkspaceRejectedException;

/** Answers for a workspace that the rules refuse to create. */
@RestControllerAdvice
class WorkspaceExceptionHandler {

	/** 403, 409 or 400 depending on the reason, with the reason as a machine-readable property. */
	@ExceptionHandler(WorkspaceRejectedException.class)
	ProblemDetail rejected(WorkspaceRejectedException e) {
		ProblemDetail problem = ProblemDetail.forStatusAndDetail(e.reason().status(), e.getMessage());
		problem.setProperty("reason", e.reason().name());
		return problem;
	}
}
