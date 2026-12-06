package com.echo.app.model;

import com.echo.port.Clock;
import com.echo.port.LlmPort;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.scheduling.annotation.EnableScheduling;

import java.time.Duration;

/** M7 装配：提供方注册表、预算、熔断路由、本地探测。 */
@Configuration
@EnableScheduling
public class ModelConfig {

    @Bean
    public ProviderRegistry providerRegistry(JdbcTemplate jdbc, org.springframework.core.env.Environment environment,
                                             @Value("${echo.llm.base-url:https://api.deepseek.com}") String cloudBaseUrl,
                                             @Value("${echo.llm.api-key-ref:DEEPSEEK_API_KEY}") String apiKeyRef,
                                             @Value("${echo.llm.model:deepseek-chat}") String model) {
        ProviderRegistry registry = new ProviderRegistry(jdbc, environment);
        registry.seedIfEmpty(cloudBaseUrl, apiKeyRef, model);
        return registry;
    }

    @Bean
    public BudgetGuard budgetGuard(JdbcTemplate jdbc,
                                   @Value("${echo.model.daily-budget-cny:0.5}") double dailyBudgetCny) {
        return new BudgetGuard(jdbc, dailyBudgetCny);
    }

    @Bean
    public ModelRouter modelRouter(ProviderRegistry registry, BudgetGuard budget, Clock clock,
                                   @Value("${echo.model.privacy:PREFER_LOCAL}") String privacy,
                                   @Value("${echo.model.timeout-ms:60000}") long timeoutMs,
                                   ObjectProvider<ModelCallEvent.Sink> sinks) {
        ModelRouter router = new ModelRouter(registry, ModelRouter.openAiCompatible(Duration.ofMillis(timeoutMs)),
                budget, clock, ModelRouter.PrivacyPolicy.valueOf(privacy.toUpperCase()));
        sinks.orderedStream().forEach(router::addSink);
        return router;
    }

    @Bean
    @Primary
    public LlmPort llmPort(ModelRouter router) {
        return router;
    }

    @Bean
    public LocalModelProbe localModelProbe(ProviderRegistry registry, Clock clock) {
        return new LocalModelProbe(registry, clock);
    }
}
