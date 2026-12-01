package it.uniupo.pissir.connectedgames.device;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;

/**
 * Coda locale degli elementi inviati al server e non ancora confermati (UC-37): eventi e risultati
 * delle partite. Un elemento esce dalla coda solo con la conferma applicativa sul topic
 * {@code conferme}, non con il PUBACK del broker; fino ad allora viene ritrasmesso. Il server
 * riconosce i duplicati dalla {@code idempotencyKey}.
 *
 * <p>È in memoria: per la demo basta, un dispositivo reale la terrebbe su disco.
 */
public class PendingQueue {

    /** Elemento in attesa di conferma, con la partita a cui si riferisce. */
    public record Item(String key, String topic, String payload, long matchId, Instant enqueuedAt, Instant lastSent) {
    }

    private final Map<String, Item> items = new LinkedHashMap<>();
    private final Duration retryAfter;

    public PendingQueue(Duration retryAfter) {
        this.retryAfter = retryAfter;
    }

    public void add(String key, String topic, String payload, long matchId) {
        Instant now = Instant.now();
        items.put(key, new Item(key, topic, payload, matchId, now, now));
    }

    /** Rimuove l'elemento confermato; restituisce l'elemento se era in coda. */
    public Optional<Item> remove(String key) {
        return Optional.ofNullable(items.remove(key));
    }

    /** Elementi da ritrasmettere: tutti se {@code all}, altrimenti quelli inviati da più di {@code retryAfter}. */
    public List<Item> due(boolean all) {
        Instant limit = Instant.now().minus(retryAfter);
        List<Item> due = new ArrayList<>();
        for (Item item : items.values()) {
            if (all || item.lastSent().isBefore(limit)) {
                due.add(item);
            }
        }
        return due;
    }

    public void markSent(String key) {
        items.computeIfPresent(key, (k, item) ->
                new Item(item.key(), item.topic(), item.payload(), item.matchId(), item.enqueuedAt(), Instant.now()));
    }

    /** Vero se ci sono ancora elementi non confermati della partita. */
    public boolean hasItemsOf(long matchId) {
        return items.values().stream().anyMatch(item -> item.matchId() == matchId);
    }

    public int size() {
        return items.size();
    }

    public Optional<Instant> oldest() {
        return items.values().stream().map(Item::enqueuedAt).min(Instant::compareTo);
    }
}
