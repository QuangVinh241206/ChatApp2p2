package com.p2p.chat.event;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * Thread-safe publish/subscribe event bus decoupling the Backend P2P engine from JavaFX UI controllers.
 */
public final class AppEventBus {

    private static final Logger log = LoggerFactory.getLogger(AppEventBus.class);

    private final Map<Class<? extends AppEvent>, List<Consumer<? extends AppEvent>>> listeners =
            new ConcurrentHashMap<>();

    public <T extends AppEvent> void subscribe(Class<T> eventType, Consumer<T> listener) {
        listeners.computeIfAbsent(eventType, ignored -> new CopyOnWriteArrayList<>()).add(listener);
    }

    public <T extends AppEvent> void unsubscribe(Class<T> eventType, Consumer<T> listener) {
        List<Consumer<? extends AppEvent>> list = listeners.get(eventType);
        if (list != null) {
            list.remove(listener);
        }
    }

    @SuppressWarnings("unchecked")
    public <T extends AppEvent> void publish(T event) {
        if (event == null) {
            return;
        }
        List<Consumer<? extends AppEvent>> subscribers = listeners.get(event.getClass());
        if (subscribers == null || subscribers.isEmpty()) {
            return;
        }
        for (Consumer<? extends AppEvent> rawConsumer : subscribers) {
            try {
                ((Consumer<T>) rawConsumer).accept(event);
            } catch (Exception e) {
                log.error("Unhandled exception in event listener for {}", event.getClass().getSimpleName(), e);
            }
        }
    }
}
