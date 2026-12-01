package it.uniupo.pissir.connectedgames.edge.mqtt;

import io.javalin.http.BadGatewayResponse;
import it.uniupo.pissir.connectedgames.infrastructure.mqtt.MQTTConfig;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;

import java.nio.charset.StandardCharsets;

/** Pubblica sul broker centrale i messaggi del server verso gli edge (asyncapi-server-edge.yaml). */
public class MQTTPublisher {

    /**
     * Messaggio da pubblicare: topic, contenuto JSON, se va conservato come retained e la scadenza
     * MQTT 5 in secondi (facoltativa).
     */
    public record Evento(String topic, String payload, boolean retained, Long messageExpirySeconds) {
    }

    private final MqttClient client;
    private final MQTTConfig config;

    public MQTTPublisher(MqttClient client, MQTTConfig config) {
        this.client = client;
        this.config = config;
    }

    /** Pubblica un messaggio non retained con il QoS configurato. */
    public void publish(String topic, String msg) {
        publishEvent(new Evento(topic, msg, false, null));
    }

    /** Pubblica un messaggio con le opzioni indicate; se il broker non è raggiungibile risponde 502. */
    public void publishEvent(Evento event) {
        MqttMessage message = new MqttMessage(event.payload().getBytes(StandardCharsets.UTF_8));
        message.setQos(config.getQoS());
        message.setRetained(event.retained());
        if (event.messageExpirySeconds() != null) {
            MqttProperties properties = new MqttProperties();
            properties.setMessageExpiryInterval(event.messageExpirySeconds());
            message.setProperties(properties);
        }
        try {
            client.publish(event.topic(), message);
        } catch (MqttException e) {
            throw new BadGatewayResponse("Broker MQTT non raggiungibile.");
        }
    }
}
