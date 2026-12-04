package cz.cvut.pmassistant;

import static com.tngtech.archunit.lang.syntax.ArchRuleDefinition.noClasses;

import com.tngtech.archunit.core.importer.ImportOption;
import com.tngtech.archunit.junit.AnalyzeClasses;
import com.tngtech.archunit.junit.ArchTest;
import com.tngtech.archunit.lang.ArchRule;

import org.springframework.data.repository.CrudRepository;
import org.springframework.data.repository.PagingAndSortingRepository;

import cz.cvut.pmassistant.github.GitHubClients;

/**
 * The structural rules the design depends on: the domain does not know the LLM provider (NFR5), nothing but the
 * executor may write to GitHub (NFR1), and the layers do not reach into each other.
 */
@AnalyzeClasses(packages = "cz.cvut.pmassistant", importOptions = ImportOption.DoNotIncludeTests.class)
class ArchitectureTest {

	/** SDKs and frameworks of language-model providers. Agents and suggestions must not touch any of them. */
	static final String[] LLM_PROVIDER_SDKS = { "com.anthropic..", "com.openai..", "com.google.genai..",
			"com.google.cloud.vertexai..", "com.azure.ai..", "software.amazon.awssdk.services.bedrock..",
			"dev.langchain4j..", "org.springframework.ai..", "io.github.ollama4j.." };

	static ArchRule noDependencyOn(String... packages) {
		return noClasses().that().resideInAnyPackage("..agent..", "..suggestion..")
				.should().dependOnClassesThat().resideInAnyPackage(packages)
				.allowEmptyShould(true);
	}

	/** Only the executor (stage 4) and the writer's own package may use the write interface. */
	static ArchRule onlyTheExecutorWritesToGitHub() {
		return noClasses()
				.that().resideOutsideOfPackage("cz.cvut.pmassistant.github..")
				.and().haveSimpleNameNotEndingWith("ActionExecutor")
				.should().dependOnClassesThat().haveFullyQualifiedName("cz.cvut.pmassistant.github.GitHubWriter")
				.allowEmptyShould(true);
	}

	/**
	 * Naming the write interface is not the only way to reach it: whoever asks the clients for the writer has it. So
	 * the call is restricted as well, to the executor.
	 */
	static ArchRule onlyTheExecutorAsksForTheWriter() {
		return noClasses()
				.that().resideOutsideOfPackage("cz.cvut.pmassistant.github..")
				.and().haveSimpleNameNotEndingWith("ActionExecutor")
				.should().callMethod(GitHubClients.class, "writerFor", long.class)
				.allowEmptyShould(true);
	}

	/** Agents only suggest. Carrying a suggestion out is the executor's, and nothing in an agent package may reach it. */
	static ArchRule agentsDoNotKnowTheExecutor() {
		return noClasses().that().resideInAPackage("..agent..")
				.should().dependOnClassesThat().haveFullyQualifiedName("cz.cvut.pmassistant.suggestion.ActionExecutor")
				.allowEmptyShould(true);
	}

	/**
	 * Repositories extend the bare {@code Repository}, never {@code CrudRepository} or anything built on it
	 * ({@code JpaRepository} included): those offer {@code findById}, {@code findAll} and {@code deleteAll} without
	 * a workspace, which would let one team lead's data be reached by another's id.
	 */
	static ArchRule noRepositoryOffersLookupsWithoutAWorkspace() {
		return noClasses().should().beAssignableTo(CrudRepository.class)
				.orShould().beAssignableTo(PagingAndSortingRepository.class)
				.allowEmptyShould(true);
	}

	@ArchTest
	static final ArchRule repositoriesHaveNoLookupWithoutAWorkspace = noRepositoryOffersLookupsWithoutAWorkspace();

	@ArchTest
	static final ArchRule agentsDoNotKnowAnyLlmProviderSdk = noDependencyOn(LLM_PROVIDER_SDKS);

	@ArchTest
	static final ArchRule theLlmModelAndPortDoNotKnowAnyLlmProviderSdk = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.llm")
			.or().resideInAPackage("cz.cvut.pmassistant.llm.model..")
			.should().dependOnClassesThat().resideInAnyPackage(LLM_PROVIDER_SDKS)
			.allowEmptyShould(true);

	@ArchTest
	static final ArchRule agentsOnlyKnowTheLlmPortNotItsAdapters = noClasses()
			.that().resideInAnyPackage("..agent..", "..suggestion..")
			.should().dependOnClassesThat().resideInAnyPackage("cz.cvut.pmassistant.llm.gateway..")
			.allowEmptyShould(true);

	@ArchTest
	static final ArchRule theLlmPackageDoesNotKnowTheRestOfTheApplication = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.llm..")
			.should().dependOnClassesThat().resideInAnyPackage("cz.cvut.pmassistant.agent..",
					"cz.cvut.pmassistant.github..", "cz.cvut.pmassistant.suggestion..", "cz.cvut.pmassistant.tenant..");

	@ArchTest
	static final ArchRule theLlmModelIsPlainJava = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.llm.model..")
			.should().dependOnClassesThat().resideInAnyPackage("org.springframework..", "jakarta.persistence..",
					"org.hibernate..");

	@ArchTest
	static final ArchRule theAgentLoopDoesNotKnowTheDatabase = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.agent")
			.should().dependOnClassesThat().resideInAnyPackage("cz.cvut.pmassistant.agent.persistence..",
					"jakarta.persistence..", "org.springframework.data..", "org.hibernate..");

	/** The triage agent works on snapshots and plain data: no entities, no database access of its own. */
	@ArchTest
	static final ArchRule theTriageAgentDoesNotKnowTheDatabase = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.agent.triage..")
			.should().dependOnClassesThat().resideInAnyPackage("..persistence..", "jakarta.persistence..",
					"org.springframework.data..", "org.hibernate..")
			.orShould().dependOnClassesThat().haveFullyQualifiedName("cz.cvut.pmassistant.tenant.labels.RepositoryLabel")
			.allowEmptyShould(true);

	@ArchTest
	static final ArchRule githubClientDoesNotKnowAgentsOrLlm = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.github..")
			.should().dependOnClassesThat().resideInAnyPackage("cz.cvut.pmassistant.agent..",
					"cz.cvut.pmassistant.llm..", "cz.cvut.pmassistant.suggestion..");

	@ArchTest
	static final ArchRule githubClientDoesNotKnowTenants = noClasses()
			.that().resideInAPackage("cz.cvut.pmassistant.github..")
			.should().dependOnClassesThat().resideInAPackage("cz.cvut.pmassistant.tenant..");

	@ArchTest
	static final ArchRule onlyTheExecutorMayWriteToGitHub = onlyTheExecutorWritesToGitHub();

	@ArchTest
	static final ArchRule onlyTheExecutorMayAskForTheWriter = onlyTheExecutorAsksForTheWriter();

	@ArchTest
	static final ArchRule noAgentKnowsTheExecutor = agentsDoNotKnowTheExecutor();
}
