package com.garrage.dvm.annotation;

import com.garrage.dvm.config.DVMListenerProcessorRegistrar;
import org.springframework.context.annotation.Import;

import java.lang.annotation.*;

/**
 * Add to any {@code @Configuration} class to activate scanning of
 * {@link DVMListener @DVMListener}-annotated methods in the application context.
 *
 * <pre>{@code
 * @Configuration
 * @EnableDVMListeners
 * public class AppConfig { ... }
 * }</pre>
 *
 * When Spring Boot auto-configuration is active this annotation is optional —
 * the auto-configuration registers the processor automatically.
 */
@Target(ElementType.TYPE)
@Retention(RetentionPolicy.RUNTIME)
@Documented
@Import(DVMListenerProcessorRegistrar.class)
public @interface EnableDVMListeners {
}
