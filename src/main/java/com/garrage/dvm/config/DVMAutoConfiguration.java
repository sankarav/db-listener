package com.garrage.dvm.config;

import com.garrage.dvm.processor.DVMListenerAnnotationBeanPostProcessor;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.AutoConfigureAfter;
import org.springframework.boot.autoconfigure.condition.ConditionalOnClass;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.jdbc.JdbcTemplateAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * Auto-configuration that registers the {@link DVMListenerAnnotationBeanPostProcessor}.
 *
 * <p>Runs after {@link JdbcTemplateAutoConfiguration} so that a {@link JdbcTemplate}
 * bean definition is guaranteed to be registered before our processor starts up.
 */
@AutoConfiguration
@ConditionalOnClass(JdbcTemplate.class)
@AutoConfigureAfter(JdbcTemplateAutoConfiguration.class)
public class DVMAutoConfiguration {

    @Bean
    @ConditionalOnMissingBean
    public DVMListenerAnnotationBeanPostProcessor dvmListenerAnnotationBeanPostProcessor() {
        // JdbcTemplate is resolved lazily in afterSingletonsInstantiated() — after all
        // singletons (including JdbcTemplate) are fully initialized.
        return new DVMListenerAnnotationBeanPostProcessor();
    }
}
