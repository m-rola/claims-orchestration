package it.rolaconsulting.claims.review;

import java.nio.file.Path;
import java.time.Clock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.ai.chat.client.ChatClient;
import org.springframework.ai.chat.model.ChatModel;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code claims.ai.mode}: {@code replay} (default; recorded answers, no API key) or {@code live}
 * (a real model; needs {@code CLAIMS_AI_PROVIDER} and its API key, see application.yaml).
 */
@Configuration(proxyBeanMethods = false)
class EstimateReaderConfiguration {

    private static final Logger log = LoggerFactory.getLogger(EstimateReaderConfiguration.class);

    @Bean
    EstimateReader estimateReader(@Value("${claims.ai.mode}") String mode,
                                  @Value("${claims.ai.record-directory:}") String recordDirectory,
                                  ObjectProvider<ChatModel> chatModels,
                                  ObjectProvider<ChatClient.Builder> chatClients,
                                  JsonMapper json, Clock clock, Environment environment) {
        if (!"live".equals(mode)) {
            log.info("Estimate review: replay of recorded AI answers ({})", ReplayEstimateReader.DIRECTORY);
            return new ReplayEstimateReader(json);
        }
        if (chatModels.getIfAvailable() == null) {
            throw new IllegalStateException(
                    "claims.ai.mode=live needs an AI provider: set CLAIMS_AI_PROVIDER (e.g. openai) and its API key");
        }
        String provider = environment.getProperty("spring.ai.model.chat", "");
        String model = environment.getProperty("spring.ai." + provider + ".chat.model", provider);
        Path record = recordDirectory.isBlank() ? null : Path.of(recordDirectory);
        log.info("Estimate review: live AI, model {}, prompt {}{}", model, EstimateReader.PROMPT_VERSION,
                record == null ? "" : ", recording answers to " + record);
        return new LiveEstimateReader(chatClients.getObject().build(), model, record, json, clock);
    }
}
