package cz.cvut.pmassistant.config;

import java.time.Duration;

import cz.cvut.pmassistant.agent.RunLimits;

import jakarta.validation.Valid;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;
import org.springframework.validation.annotation.Validated;

/**
 * Typed application configuration (prefix {@code app}).
 * Required values have no defaults: the application refuses to start if any is missing.
 */
@ConfigurationProperties(prefix = "app")
@Validated
public record AppProperties(
        @Valid @NotNull Github github,
        @Valid @NotNull Llm llm,
        @Valid @NotNull Defaults defaults,
        @Valid @DefaultValue @NotNull Triage triage) {

    public record Github(
            @Required String appId,
            @Required String appSlug,
            @Required String privateKeyPath,
            @Required String clientId,
            @Required String clientSecret,
            String webhookSecret,
            @Required String apiVersion) {
    }

    /**
     * The language-model endpoint. It speaks the OpenAI chat-completions protocol (OpenAI itself, or a local
     * server such as Ollama). The API key is optional: local servers need none.
     */
    public record Llm(
            @Required String baseUrl,
            String apiKey,
            @Required String model) {
    }

    /**
     * Limits that apply to every workspace.
     *
     * @param dailyTokenQuota   most tokens the runs of one workspace may use within 24 hours
     * @param maxConcurrentRuns most runs of one workspace that may be in progress at once
     * @param staleRunAfter     a run still marked as running after this long is taken for dead (the process
     *                          crashed) and no longer counts against the limit above
     */
    public record Defaults(
            @Positive long dailyTokenQuota,
            @DefaultValue("2") @Positive int maxConcurrentRuns,
            @DefaultValue("15m") @NotNull Duration staleRunAfter) {
    }

    /**
     * Settings of the triage agent. There are no categories or priorities here: the agent takes them from the
     * labels of the repository it works on.
     */
    public record Triage(@Valid @DefaultValue @NotNull Limits limits) {
    }

    /**
     * The hard limits of one run (NFR8); a run that reaches one of them fails.
     *
     * @param maxSteps        most model calls
     * @param maxDuration     most wall-clock time for the whole run (local models may need more than the default)
     * @param maxTotalTokens  most input plus output tokens over the whole run
     * @param toolTimeout     most time for one tool call
     * @param maxOutputTokens most tokens the model may write in one answer
     */
    public record Limits(
            @DefaultValue("10") @Positive int maxSteps,
            @DefaultValue("90s") @NotNull Duration maxDuration,
            @DefaultValue("60000") @Positive long maxTotalTokens,
            @DefaultValue("30s") @NotNull Duration toolTimeout,
            @DefaultValue("4096") @Positive int maxOutputTokens) {

        public RunLimits toRunLimits() {
            return new RunLimits(maxSteps, maxDuration, maxTotalTokens, toolTimeout, maxOutputTokens);
        }
    }
}
