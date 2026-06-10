package com.garrage.dvm.processor;

import com.garrage.dvm.annotation.DVMListener;
import com.garrage.dvm.annotation.OffsetStoreType;
import com.garrage.dvm.container.DVMAcknowledger;
import com.garrage.dvm.container.DVMListenerContainer;
import com.garrage.dvm.mapping.DVMRowMapper;
import com.garrage.dvm.mapping.RecordOffsetInspector;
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
import java.lang.reflect.ParameterizedType;
import java.lang.reflect.Type;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.sql.Timestamp;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Scans every Spring bean for {@link DVMListener @DVMListener}-annotated methods and
 * creates a {@link DVMListenerContainer} for each.
 *
 * <p>Two method signatures are supported:
 * <ul>
 *   <li>{@code void onX(List<T> records)} — <b>typed mode</b>: {@code T} must have a
 *       {@code @RecordOffset} field; rows are mapped and the batch is delivered as a list.</li>
 *   <li>{@code void onX(DVMRecord)}, {@code void onX(Map<String,Object>)}, or {@code void onX()}
 *       — <b>classic mode</b>: uses {@code LS_TIMESTAMP} as the offset column.</li>
 * </ul>
 */
public class DVMListenerAnnotationBeanPostProcessor
        implements BeanPostProcessor, BeanFactoryAware, ApplicationContextAware,
                   SmartInitializingSingleton {

    private static final Logger log = LoggerFactory.getLogger(DVMListenerAnnotationBeanPostProcessor.class);

    private ApplicationContext applicationContext;
    private BeanFactory beanFactory;
    private final JdbcTemplate jdbcTemplate;

    private final List<PendingEndpoint> pending = new ArrayList<>();

    public DVMListenerAnnotationBeanPostProcessor(JdbcTemplate jdbcTemplate) {
        this.jdbcTemplate = jdbcTemplate;
    }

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
        for (Method method : bean.getClass().getDeclaredMethods()) {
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

            DVMListenerContainer container = buildContainer(ep, ann, jdbc, store, resolvedOffsetKey);

            String beanName = "dvmListenerContainer-" + ann.id();
            ctx.getBeanFactory().registerSingleton(beanName, container);
            log.info("DVMListener [{}]: registered on {}.{}()", ann.id(),
                     ep.bean.getClass().getSimpleName(), ep.method.getName());
        }
        pending.clear();
    }

    // -------------------------------------------------------------------------
    // Container construction — typed vs classic
    // -------------------------------------------------------------------------

    @SuppressWarnings({"unchecked", "rawtypes"})
    private DVMListenerContainer buildContainer(PendingEndpoint ep, DVMListener ann,
                                                JdbcTemplate jdbc, OffsetStore store,
                                                String offsetKey) {
        Class<?> listElementType = resolveListElementType(ep.method);

        if (listElementType != null) {
            boolean manualCommit = isManualCommit(ep.method);
            RecordOffsetInspector inspector = new RecordOffsetInspector<>(listElementType);
            DVMRowMapper rowMapper = new DVMRowMapper<>(listElementType);
            Function<Object, Timestamp> extractor = inspector::extractOffset;

            log.info("DVMListener [{}]: commit mode = {}", ann.id(), manualCommit ? "MANUAL" : "AUTO");

            return new DVMListenerContainer(
                    ann.id(), ann.table(), ann.batchSize(), ann.pollIntervalMs(),
                    jdbc, store, offsetKey, ep.bean, ep.method,
                    rowMapper, extractor, inspector.getOffsetColumn(), manualCommit);
        }

        // Classic mode — always auto-commit per record
        return new DVMListenerContainer(
                ann.id(), ann.table(), ann.batchSize(), ann.pollIntervalMs(),
                jdbc, store, offsetKey, ep.bean, ep.method);
    }

    /**
     * Returns the element type {@code T} if the first parameter is {@code List<T>},
     * otherwise returns {@code null} (classic mode).
     * Accepts both 1-param (auto) and 2-param (manual) signatures.
     */
    private Class<?> resolveListElementType(Method method) {
        if (method.getParameterCount() < 1 || method.getParameterCount() > 2) return null;
        Type param = method.getGenericParameterTypes()[0];
        if (!(param instanceof ParameterizedType pt)) return null;
        if (!List.class.isAssignableFrom((Class<?>) pt.getRawType())) return null;
        Type[] args = pt.getActualTypeArguments();
        if (args.length != 1 || !(args[0] instanceof Class)) return null;
        return (Class<?>) args[0];
    }

    /**
     * Returns {@code true} when the second parameter is {@link DVMAcknowledger},
     * indicating the listener wants manual offset control.
     */
    private boolean isManualCommit(Method method) {
        if (method.getParameterCount() < 2) return false;
        return DVMAcknowledger.class.isAssignableFrom(method.getParameterTypes()[1]);
    }

    // -------------------------------------------------------------------------
    // Offset store factory
    // -------------------------------------------------------------------------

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
