package com.example.shop.order.outbox;

import com.example.shop.common.event.OrderEvents;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

@Configuration(proxyBeanMethods = false)
class KafkaTopicConfig {

    @Bean
    NewTopic orderEventsTopic(@Value("${app.kafka.partitions:3}") int partitions,
            @Value("${app.kafka.replication-factor:1}") short replicationFactor) {
        return TopicBuilder.name(OrderEvents.TOPIC).partitions(partitions).replicas(replicationFactor).build();
    }
}
