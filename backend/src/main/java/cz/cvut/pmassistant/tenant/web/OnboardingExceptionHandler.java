package cz.cvut.pmassistant.tenant.web;

import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

import cz.cvut.pmassistant.tenant.InstallationNotAccessibleException;

/** Answers for the failures of the onboarding flow. */
@RestControllerAdvice
class OnboardingExceptionHandler {

	/** The installation is not one of the user's: refused, with nothing stored. */
	@ExceptionHandler(InstallationNotAccessibleException.class)
	ProblemDetail installationNotAccessible(InstallationNotAccessibleException e) {
		return ProblemDetail.forStatusAndDetail(HttpStatus.FORBIDDEN,
				"This installation does not belong to your GitHub account");
	}
}
