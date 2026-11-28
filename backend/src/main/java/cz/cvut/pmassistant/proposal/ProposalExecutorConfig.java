package cz.cvut.pmassistant.proposal;

import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * The worker that carries out approved proposals in the background, so an approval is answered at once. It has
 * a thread of its own: an approval must not wait behind agent runs, which can take a minute each. One thread is
 * enough, the work is a few short requests, and it keeps the writes to GitHub in the order of the approvals.
 */
@Configuration(proxyBeanMethods = false)
class ProposalExecutorConfig {

	@Bean(name = "proposalExecutor")
	ThreadPoolTaskExecutor proposalExecutor() {
		ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
		executor.setThreadNamePrefix("proposal-");
		executor.setCorePoolSize(1);
		executor.setMaxPoolSize(1);
		executor.setQueueCapacity(50);
		return executor;
	}
}
