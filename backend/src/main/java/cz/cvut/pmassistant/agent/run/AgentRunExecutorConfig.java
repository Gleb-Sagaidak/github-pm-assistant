package cz.cvut.pmassistant.agent.run;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The workers that run agents in the background, so a request returns at once with the id of its run. Two threads
 * work, up to four when twenty runs are already waiting; a run that finds the queue full is refused. Each run
 * mostly waits for the model, so a few threads are enough, and the limits keep the load on the shared LLM key and
 * on GitHub small.
 */
@Configuration(proxyBeanMethods = false)
class AgentRunExecutorConfig {

	@Bean(name = "agentRunExecutor")
	ThreadPoolTaskExecutor agentRunExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setThreadNamePrefix("agent-run-");
		executor.setCorePoolSize(2);
		executor.setMaxPoolSize(4);
		executor.setQueueCapacity(20);
		return executor;
	}
}
