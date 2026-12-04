package cz.cvut.pmassistant.suggestion;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The worker that carries out approved suggestions in the background, so an approval is answered at once. It has
 * a thread of its own: an approval must not wait behind agent runs, which can take a minute each. One thread is
 * enough, the work is a few short requests, and it keeps the writes to GitHub in the order of the approvals.
 */
@Configuration(proxyBeanMethods = false)
class SuggestionExecutorConfig {

	@Bean(name = "suggestionExecutor")
	ThreadPoolTaskExecutor suggestionExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setThreadNamePrefix("suggestion-");
		executor.setCorePoolSize(1);
		executor.setMaxPoolSize(1);
		executor.setQueueCapacity(50);
		return executor;
	}
}
