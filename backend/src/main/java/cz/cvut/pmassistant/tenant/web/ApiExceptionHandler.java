package cz.cvut.pmassistant.tenant.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.tenant.UserTokenUnavailableException;
import cz.cvut.pmassistant.tenant.WorkspaceNotFoundException;

/** Turns the tenant exceptions into the HTTP answers the design asks for. */
@RestControllerAdvice
class ApiExceptionHandler {

	/** Someone else's workspace (or repository in it) and a missing one are both 404: existence is not revealed. */
	@ExceptionHandler(WorkspaceNotFoundException.class)
	ProblemDetail workspaceNotFound(WorkspaceNotFoundException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.NOT_FOUND, "Not found");
	}

	/** The GitHub token of the session is gone or expired: the client should sign in again. */
	@ExceptionHandler(UserTokenUnavailableException.class)
	ProblemDetail userTokenUnavailable(UserTokenUnavailableException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.UNAUTHORIZED, "Sign in with GitHub again");
	}
}
