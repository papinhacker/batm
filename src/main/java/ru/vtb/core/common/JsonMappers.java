package ru.vtb.core.common;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.core.JsonParser;
import com.fasterxml.jackson.databind.DeserializationContext;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonDeserializer;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.ObjectWriter;
import com.fasterxml.jackson.databind.deser.DeserializationProblemHandler;
import com.fasterxml.jackson.dataformat.xml.XmlMapper;

import java.io.IOException;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * Общие настроенные экземпляры Jackson (потокобезопасны после настройки) — вместо {@code new ObjectMapper()}
 * на каждый вызов.
 * <ul>
 *     <li>{@link #JSON}: неизвестное поле в JSON не роняет разбор (модели Kafka не ломаются от нового поля
 *     сообщения), но пишется warning «класс + поле» — один раз на пару, чтобы изменение контракта не прошло
 *     незамеченным;</li>
 *     <li>{@link #JSON_NON_NULL}: та же конфигурация, но null-поля не сериализуются (включение null в Jackson
 *     задаётся на уровне mapper, поэтому это копия {@link #JSON});</li>
 *     <li>{@link #XML}: XmlMapper с прежней (строгой) конфигурацией.</li>
 * </ul>
 */
public final class JsonMappers {

    public static final ObjectMapper JSON = create(Log::warning);
    public static final ObjectMapper JSON_NON_NULL = JSON.copy().setSerializationInclusion(JsonInclude.Include.NON_NULL);
    public static final XmlMapper XML = new XmlMapper();

    /** Писатели с отступами (кэш: ObjectWriter неизменяем и потокобезопасен) */
    public static final ObjectWriter JSON_PRETTY = JSON.writerWithDefaultPrettyPrinter();
    public static final ObjectWriter JSON_NON_NULL_PRETTY = JSON_NON_NULL.writerWithDefaultPrettyPrinter();

    private JsonMappers() {
    }

    /**
     * @param warnings куда писать предупреждения о неизвестных полях (по умолчанию — Log.warning)
     * @return ObjectMapper: неизвестные поля пропускаются с предупреждением
     */
    public static ObjectMapper create(Consumer<String> warnings) {
        return new ObjectMapper()
                .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
                .addHandler(new UnknownPropertyWarning(warnings));
    }

    /**
     * Неизвестное поле: предупреждение один раз на «класс + поле», значение пропускается.
     */
    static final class UnknownPropertyWarning extends DeserializationProblemHandler {

        private final Consumer<String> warnings;
        private final Set<String> reported = ConcurrentHashMap.newKeySet();

        UnknownPropertyWarning(Consumer<String> warnings) {
            this.warnings = Objects.requireNonNull(warnings);
        }

        @Override
        public boolean handleUnknownProperty(DeserializationContext ctxt, JsonParser p, JsonDeserializer<?> deserializer,
                                             Object beanOrClass, String propertyName) throws IOException {
            String type = beanOrClass instanceof Class<?> c ? c.getName() : beanOrClass.getClass().getName();
            if (reported.add(type + "#" + propertyName)) {
                warnings.accept("Неизвестное поле '%s' в %s — пропущено (изменился контракт сообщения?)"
                        .formatted(propertyName, type));
            }
            p.skipChildren();
            return true;
        }
    }
}
