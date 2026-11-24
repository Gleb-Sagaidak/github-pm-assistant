package cz.cvut.pmassistant.tenant.web;

import java.util.List;

import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import cz.cvut.pmassistant.tenant.OnboardingService;
import cz.cvut.pmassistant.tenant.OnboardingService.ProjectChoices;
import cz.cvut.pmassistant.tenant.OnboardingService.RepositoryChoice;
import cz.cvut.pmassistant.tenant.UserGitHubAccess;

/** The lists behind the "create a workspace" steps. {@code installationId} is the numeric id from GitHub. */
@RestController
@RequestMapping("/api/github/installations/{installationId}")
class InstallationResourcesController {

	private final UserGitHubAccess userGitHub;
	private final OnboardingService onboarding;

	InstallationResourcesController(UserGitHubAccess userGitHub, OnboardingService onboarding) {
		this.userGitHub = userGitHub;
		this.onboarding = onboarding;
	}

	@GetMapping("/repositories")
	List<RepositoryChoice> repositories(@PathVariable long installationId, Authentication authentication) {
		return onboarding.repositories(userGitHub.clientFor(authentication), installationId);
	}

	@GetMapping("/projects")
	ProjectChoices projects(@PathVariable long installationId, Authentication authentication) {
		return onboarding.projects(userGitHub.clientFor(authentication), installationId);
	}
}
