package com.seatrush.messaging;

import java.nio.charset.StandardCharsets;
import java.util.concurrent.CompletableFuture;
import org.apache.kafka.clients.admin.NewTopic;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.common.TopicPartition;
import org.apache.kafka.common.header.Header;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.task.SimpleAsyncTaskExecutor;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.kafka.config.ContainerCustomizer;
import org.springframework.kafka.config.TopicBuilder;
import org.springframework.kafka.core.KafkaAdmin;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.ConcurrentMessageListenerContainer;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.kafka.support.ExponentialBackOffWithMaxRetries;
import org.springframework.kafka.support.KafkaHeaders;
import org.springframework.stereotype.Component;
import tools.jackson.core.JacksonException;

@Configuration
@ConditionalOnProperty(name = "seatrush.messaging.transport", havingValue = "kafka", matchIfMissing = true)
class KafkaMessaging {
    private static final int PARTITIONS = 3;

    @Bean
    KafkaAdmin.NewTopics seatRushTopics() {
        return new KafkaAdmin.NewTopics(
                topic(Topics.BOOKINGS), topic(Topics.PAYMENTS), topic(Topics.RESERVATIONS),
                topic(Topics.BOOKINGS + Topics.DLT_SUFFIX), topic(Topics.PAYMENTS + Topics.DLT_SUFFIX),
                topic(Topics.RESERVATIONS + Topics.DLT_SUFFIX));
    }

    private static NewTopic topic(String name) {
        return TopicBuilder.name(name).partitions(PARTITIONS).build();
    }

    @Bean
    EventTransport kafkaTransport(KafkaTemplate<String, String> kafka) {
        return (topic, key, payload) -> kafka.send(topic, key, payload).thenApply(result -> null);
    }

    /** Three retries with backoff, then the dead-letter topic. A retry blocks the messages behind it, so failures that cannot
     *  heal skip the retries: unreadable messages, and ones that refer to something that does not exist. */
    @Bean
    DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> kafka) {
        ExponentialBackOffWithMaxRetries backOff = new ExponentialBackOffWithMaxRetries(3);
        backOff.setInitialInterval(300);
        backOff.setMultiplier(3);
        DefaultErrorHandler handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(record.topic() + Topics.DLT_SUFFIX, record.partition())), backOff);
        handler.addNotRetryableExceptions(JacksonException.class, DataIntegrityViolationException.class);
        return handler;
    }

    /**
     * Consumers get platform threads. KafkaConsumer.poll blocks inside a synchronized selector, which on Java 21 pins
     * a virtual thread to its carrier. There is one carrier per core, so three idle consumers would leave a small
     * machine with none for HTTP requests.
     */
    @Bean
    ContainerCustomizer<Object, Object, ConcurrentMessageListenerContainer<Object, Object>> platformThreadConsumers() {
        return container -> container.getContainerProperties()
                .setListenerTaskExecutor(new SimpleAsyncTaskExecutor("kafka-listener-"));
    }

    @Component
    @ConditionalOnProperty(name = "seatrush.messaging.transport", havingValue = "kafka", matchIfMissing = true)
    static class Listeners {
        private final EventDispatcher dispatcher;
        private final JdbcClient jdbc;

        Listeners(EventDispatcher dispatcher, JdbcClient jdbc) {
            this.dispatcher = dispatcher;
            this.jdbc = jdbc;
        }

        @KafkaListener(groupId = "seatrush-notifications", topics = {Topics.BOOKINGS, Topics.PAYMENTS, Topics.RESERVATIONS})
        void notifications(ConsumerRecord<String, String> record) {
            dispatcher.dispatch("notifications", record.value());
        }

        @KafkaListener(groupId = "seatrush-audit", topics = {Topics.BOOKINGS, Topics.PAYMENTS, Topics.RESERVATIONS})
        void audit(ConsumerRecord<String, String> record) {
            dispatcher.dispatch("audit", record.value());
        }

        /** The consumer that failed, so a replay does not run the others again. */
        private static String consumer(ConsumerRecord<String, String> record) {
            Header group = record.headers().lastHeader(KafkaHeaders.DLT_ORIGINAL_CONSUMER_GROUP);
            return group == null ? null : new String(group.value(), StandardCharsets.UTF_8).replaceFirst("^seatrush-", "");
        }

        /** Dead letters are stored so an operator can see them in the admin console. */
        @KafkaListener(groupId = "seatrush-dead-letters", topics = {Topics.BOOKINGS + Topics.DLT_SUFFIX,
                Topics.PAYMENTS + Topics.DLT_SUFFIX, Topics.RESERVATIONS + Topics.DLT_SUFFIX})
        void deadLetter(ConsumerRecord<String, String> record) {
            Header error = record.headers().lastHeader(KafkaHeaders.DLT_EXCEPTION_MESSAGE);
            jdbc.sql("INSERT INTO dead_letters (topic, message_key, payload, error, consumer) VALUES (?, ?, ?, ?, ?)")
                    .params(record.topic(), record.key(), record.value(),
                            error == null ? null : new String(error.value(), StandardCharsets.UTF_8), consumer(record))
                    .update();
        }
    }
}
