package com.webhookdispatcher.config;

import java.net.http.HttpClient;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.atomic.AtomicInteger;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.scheduling.annotation.EnableScheduling;

/**
 * Configures HTTP client, bounded worker executor, and optional scheduling for webhook dispatch.
 */
@Configuration
@EnableConfigurationProperties(DispatcherProperties.class)
public class DispatcherConfig {

    @Configuration
    @ConditionalOnProperty(name = "app.dispatcher.enabled", havingValue = "true", matchIfMissing = true)
    @EnableScheduling
    static class SchedulingConfiguration {
    }

    @Bean(name = "dispatcherExecutor", destroyMethod = "shutdown")
    public ExecutorService dispatcherExecutor(DispatcherProperties properties) {
        AtomicInteger threadIndex = new AtomicInteger(1);
        return Executors.newFixedThreadPool(properties.getWorkerThreads(), runnable -> {
            Thread thread = new Thread(runnable, "webhook-dispatch-" + threadIndex.getAndIncrement());
            thread.setDaemon(true);
            return thread;
        });
    }

    @Bean
    public HttpClient webhookJdkHttpClient(DispatcherProperties properties) {
        return HttpClient.newBuilder()
                .connectTimeout(properties.getConnectTimeout())
                .followRedirects(HttpClient.Redirect.NEVER)
                .build();
    }
}
