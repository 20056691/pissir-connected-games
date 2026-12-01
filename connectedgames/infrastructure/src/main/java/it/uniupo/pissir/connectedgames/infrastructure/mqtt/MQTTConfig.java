package it.uniupo.pissir.connectedgames.infrastructure.mqtt;

import java.util.List;

/** Configurazione della connessione al broker MQTT: indirizzo, client, QoS e topic da sottoscrivere. */
public class MQTTConfig {

    private final String brokerUrl;
    private final String clientId;
    private final int qos;
    private final List<String> topics;

    public MQTTConfig(String brokerUrl, String clientId, int qos, List<String> topics) {
        if (qos < 0 || qos > 2) {
            throw new IllegalArgumentException("QoS MQTT non valido: " + qos);
        }
        this.brokerUrl = brokerUrl;
        this.clientId = clientId;
        this.qos = qos;
        this.topics = List.copyOf(topics);
    }

    public String getBrokerUrl() {
        return brokerUrl;
    }

    public String getClientId() {
        return clientId;
    }

    public int getQoS() {
        return qos;
    }

    /** Filtri dei topic da sottoscrivere (possono contenere i caratteri jolly + e #). */
    public List<String> getTopics() {
        return topics;
    }
}
