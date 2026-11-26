package cz.cvut.pmassistant.api;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.github.http.GitHubApiException;

/**
 * Writes out the answers of requests that failed: an {@link ApiException} as its own status and detail, and a
 * failure of GitHub as 502, since GitHub is the upstream here and nothing was changed: the request may be repeated.
 */
@RestControllerAdvice
class ApiExceptionHandler {

	@ExceptionHandler(ApiException.class)
	ProblemDetail refused(ApiException e) {
		return e.getBody();
	}

	@ExceptionHandler(GitHubApiException.class)
	ProblemDetail gitHubFailed(GitHubApiException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.BAD_GATEWAY, "GitHub could not be reached: " + e.getMessage());
	}
}
