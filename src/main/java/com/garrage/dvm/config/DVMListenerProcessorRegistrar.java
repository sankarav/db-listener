package com.garrage.dvm.config;

import com.garrage.dvm.processor.DVMListenerAnnotationBeanPostProcessor;
import org.springframework.beans.factory.support.BeanDefinitionBuilder;
import org.springframework.beans.factory.support.BeanDefinitionRegistry;
import org.springframework.context.annotation.ImportBeanDefinitionRegistrar;
import org.springframework.core.type.AnnotationMetadata;

/**
 * Registers {@link DVMListenerAnnotationBeanPostProcessor} as a BeanDefinition
 * (not a singleton instance) so Spring can inject its {@code JdbcTemplate}
 * constructor argument via normal dependency resolution.
 */
public class DVMListenerProcessorRegistrar implements ImportBeanDefinitionRegistrar {

    private static final String BEAN_NAME =
            "com.garrage.dvm.processor.DVMListenerAnnotationBeanPostProcessor";

    @Override
    public void registerBeanDefinitions(AnnotationMetadata metadata,
                                        BeanDefinitionRegistry registry) {
        if (!registry.containsBeanDefinition(BEAN_NAME)) {
            registry.registerBeanDefinition(BEAN_NAME,
                    BeanDefinitionBuilder
                            .genericBeanDefinition(DVMListenerAnnotationBeanPostProcessor.class)
                            .getBeanDefinition());
        }
    }
}
