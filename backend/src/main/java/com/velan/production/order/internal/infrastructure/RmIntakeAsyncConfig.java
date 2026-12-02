package com.velan.production.order.internal.infrastructure;

import java.util.concurrent.Executor;
import java.util.concurrent.ThreadPoolExecutor;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.concurrent.ThreadPoolTaskExecutor;

/**
 * Dedicated bounded single-thread executor for asynchronous RM intake triggers (Po requirement A2).
 * Extra triggers arriving while the queue is full are discarded safely because
 * {@link com.velan.production.order.internal.application.RmScIntakeWorker} is lock-guarded.
 */
@Configuration
class RmIntakeAsyncConfig {

    @Bean(name = "rmIntakeTaskExecutor")
    Executor rmIntakeTaskExecutor() {
        ThreadPoolTaskExecutor executor = new ThreadPoolTaskExecutor();
        executor.setCorePoolSize(1);
        executor.setMaxPoolSize(1);
        executor.setQueueCapacity(2);
        executor.setThreadNamePrefix("rm-intake-");
        executor.setRejectedExecutionHandler(new ThreadPoolExecutor.DiscardPolicy());
        executor.setWaitForTasksToCompleteOnShutdown(true);
        executor.setAwaitTerminationSeconds(10);
        executor.initialize();
        return executor;
    }
}
