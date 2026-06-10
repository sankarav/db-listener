package com.garrage.dvm.processor;

import com.garrage.dvm.annotation.DVMListener;
import com.garrage.dvm.annotation.OffsetStoreType;
import com.garrage.dvm.container.DVMListenerContainer;
import com.garrage.dvm.offset.FileOffsetStore;
import com.garrage.dvm.offset.NoOpOffsetStore;
import com.garrage.dvm.offset.OffsetStore;
import com.garrage.dvm.offset.RedisOffsetStore;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.BeansException;
import org.springframework.beans.factory.BeanFactory;
import org.springframework.beans.factory.BeanFactoryAware;
import org.springframework.beans.factory.SmartInitializingSingleton;
import org.springframework.beans.factory.config.BeanPostProcessor;
import org.springframework.context.ApplicationContext;
import org.springframework.context.ApplicationContextAware;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.core.annotation.AnnotationUtils;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.util.StringUtils;

import java.lang.reflect.Method;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.ArrayList;
import java.util.List;

/**
 * Scans every Spring bean for {@link DVMListener @DVMListener}-annotated methods,
 * creates a {@link DVMListenerContainer} for each, and registers it in the
 * application context so that Spring lifecycle management starts/stops it.
 */
public class DVMListenerAnnotationBeanPostProcessor
        implements BeanPostProcessor, BeanFactoryAware, ApplicationContextAware,
                   SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(DVMListenerAnnotationBeanPostProcessor.class);

    private ApplicationContext applicationContext;
    private BeanFactory beanFactory;
    private final JdbcTemplate jdbcTemplate;

    // Collected before singletons are fully initialized
    private final List<PendingEndpoint> pending = new ArrayList<>();

    public DVMListenerAnnotationBeanPostProcessor(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

    /** No-arg constructor for manual registration via {@code @EnableDVMListeners} —
     *  JdbcTemplate will be looked up from the context in afterSingletonsInstantiated. */
    public DVMListenerAnnotationBeanPostProcessor() {
        this.jdbcTemplate = null;
    }

    @Override
    public void setBeanFactory(BeanFactory beanFactory) throws BeansException {
        this.beanFactory = beanFactory;
    }

    @Override
    public void setApplicationContext(ApplicationContext applicationContext) throws BeansException {
        this.applicationContext = applicationContext;
    }

    @Override
    public Object postProcessAfterInitialization(Object bean, String beanName) throws BeansException {
        Class<?> targetClass = bean.getClass();
        for (Method method : targetClass.getDeclaredMethods()) {
            DVMListener ann = AnnotationUtils.findAnnotation(method, DVMListener.class);
            if (ann != null) {
                pending.add(new PendingEndpoint(bean, method, ann));
            }
        }
        return bean;
    }

    @Override
    public void afterSingletonsInstantiated() {
        if (pending.isEmpty()) return;

        JdbcTemplate jdbc = (this.jdbcTemplate != null)
                ? this.jdbcTemplate
                : applicationContext.getBean(JdbcTemplate.class);

        ConfigurableApplicationContext ctx = (ConfigurableApplicationContext) applicationContext;

        for (PendingEndpoint ep : pending) {
            DVMListener ann = ep.annotation;
            String resolvedOffsetKey = StringUtils.hasText(ann.offsetKey()) ? ann.offsetKey() : ann.id();
            OffsetStore store = buildOffsetStore(ann, resolvedOffsetKey);

            DVMListenerContainer container = new DVMListenerContainer(
                    ann.id(), ann.table(), ann.batchSize(), ann.pollIntervalMs(),
                    jdbc, store, resolvedOffsetKey, ep.bean, ep.method);

            String beanName = "dvmListenerContainer-" + ann.id();
            ctx.getBeanFactory().registerSingleton(beanName, container);
            log.info("DVMListener [{}]: registered on {}.{}()", ann.id(),
                     ep.bean.getClass().getSimpleName(), ep.method.getName());
        }
        pending.clear();
    }

    private OffsetStore buildOffsetStore(DVMListener ann, String key) {
        return switch (ann.offsetStore()) {
            case NONE -> new NoOpOffsetStore();
            case FILE -> {
                Path dir = StringUtils.hasText(ann.offsetFileDir())
                        ? Paths.get(ann.offsetFileDir())
                        : Paths.get(System.getProperty("java.io.tmpdir"), "dvm-offsets");
                yield new FileOffsetStore(dir);
            }
            case REDIS -> {
                try {
                    var redisTemplate = applicationContext.getBean(
                            org.springframework.data.redis.core.StringRedisTemplate.class);
                    yield new RedisOffsetStore(redisTemplate);
                } catch (BeansException e) {
                    throw new IllegalStateException(
                            "DVMListener [" + key + "]: offsetStore=REDIS requires a "
                            + "StringRedisTemplate bean (add spring-data-redis + connection factory)", e);
                }
            }
        };
    }

    private record PendingEndpoint(Object bean, Method method, DVMListener annotation) {}
}
