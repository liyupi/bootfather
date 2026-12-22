package com.bootfather.core.framework.event;

import org.springframework.context.ApplicationEventPublisher;

/**
 * 轻量领域事件发布器（基于 Spring 事件总线封装，后续可无痛扩展至消息队列）。
 */
public class DomainEventPublisher {

    private final ApplicationEventPublisher delegate;

    public DomainEventPublisher(ApplicationEventPublisher delegate) {
        this.delegate = delegate;
    }

    /**
     * 发布领域事件。
     *
     * @param event 领域事件实例
     */
    public void publish(DomainEvent event) {
        delegate.publishEvent(event);
    }
}
