package io.schelm.api;

/** Access required by the application client, independently of Topic management. */
public enum KafkaTopicAccess {
    READ, WRITE, READ_WRITE
}
