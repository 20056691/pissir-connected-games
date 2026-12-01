package it.uniupo.pissir.connectedgames.edge.mqtt;

import it.uniupo.pissir.connectedgames.edge.service.SynchronizationManager;
import it.uniupo.pissir.connectedgames.infrastructure.mqtt.MQTTConfig;
import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;

/**
 * Riceve dal broker centrale i messaggi degli edge e li passa al {@link SynchronizationManager},
 * che li mette in coda: il thread di Paho non viene mai bloccato dall'elaborazione.
 */
public class MQTTSubscriber implements MqttCallback {

    /** Messaggio ricevuto: topic e contenuto JSON. */
    public record Messaggio(String topic, String payload) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(MQTTSubscriber.class);

    private final MqttClient client;
    private final MQTTConfig config;
    private final SynchronizationManager synchronizationManager;

    public MQTTSubscriber(MqttClient client, MQTTConfig config, SynchronizationManager synchronizationManager) {
        this.client = client;
        this.config = config;
        this.synchronizationManager = synchronizationManager;
    }

    public void subscribe(String topic) {
        try {
            client.subscribe(topic, config.getQoS());
        } catch (MqttException e) {
            throw new IllegalStateException("Sottoscrizione del topic " + topic + " non riuscita", e);
        }
    }

    public void onMessage(Messaggio msg) {
        synchronizationManager.bufferEvent(msg);
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        onMessage(new Messaggio(topic, new String(message.getPayload(), StandardCharsets.UTF_8)));
    }

    /**
     * Con sessione persistente il broker conserva le sottoscrizioni: alla riconnessione non vanno
     * ripetute (e non si devono chiamare metodi bloccanti del client da questo thread).
     */
    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        if (reconnect) {
            LOG.info("Riconnesso al broker MQTT {}", serverURI);
        }
    }

    @Override
    public void disconnected(MqttDisconnectResponse disconnectResponse) {
        LOG.warn("Disconnesso dal broker MQTT {}: riconnessione automatica", config.getBrokerUrl());
    }

    @Override
    public void mqttErrorOccurred(MqttException exception) {
        LOG.warn("Errore MQTT", exception);
    }

    @Override
    public void deliveryComplete(IMqttToken token) {
        // Le conferme del broker non servono: l'affidabilità è data dal QoS 1 e dall'idempotenza.
    }

    @Override
    public void authPacketArrived(int reasonCode, MqttProperties properties) {
        // Autenticazione estesa MQTT 5 non usata.
    }
}
