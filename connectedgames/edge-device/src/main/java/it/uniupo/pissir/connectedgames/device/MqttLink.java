package it.uniupo.pissir.connectedgames.device;

import org.eclipse.paho.mqttv5.client.IMqttToken;
import org.eclipse.paho.mqttv5.client.MqttCallback;
import org.eclipse.paho.mqttv5.client.MqttClient;
import org.eclipse.paho.mqttv5.client.MqttConnectionOptions;
import org.eclipse.paho.mqttv5.client.MqttDisconnectResponse;
import org.eclipse.paho.mqttv5.client.persist.MemoryPersistence;
import org.eclipse.paho.mqttv5.common.MqttException;
import org.eclipse.paho.mqttv5.common.MqttMessage;
import org.eclipse.paho.mqttv5.common.packet.MqttProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.BiConsumer;

/**
 * Collegamento a un broker MQTT 5 (centrale o locale) con sessione persistente e riconnessione
 * automatica. I messaggi ricevuti e le riconnessioni vengono passati all'{@link Executor} indicato:
 * il thread di Paho non viene mai bloccato e tutta la logica gira su un solo thread.
 */
public final class MqttLink implements MqttCallback {

    /** Last Will registrato nel CONNECT. */
    public record Will(String topic, String payload) {
    }

    private static final Logger LOG = LoggerFactory.getLogger(MqttLink.class);
    private static final int QOS = 1;

    private final String name;
    private final MqttClient client;
    private final Executor executor;
    private final BiConsumer<String, String> onMessage;
    private final Runnable onConnect;

    public MqttLink(String name, String brokerUrl, String clientId, Executor executor,
                    BiConsumer<String, String> onMessage, Runnable onConnect) throws MqttException {
        this.name = name;
        this.client = new MqttClient(brokerUrl, clientId, new MemoryPersistence());
        this.executor = executor;
        this.onMessage = onMessage;
        this.onConnect = onConnect;
        client.setCallback(this);
    }

    /** Si collega e sottoscrive i topic; le sottoscrizioni restano nella sessione persistente. */
    public void connect(Will will, String username, String password, List<String> topics) throws MqttException {
        MqttConnectionOptions options = new MqttConnectionOptions();
        options.setCleanStart(false);
        options.setSessionExpiryInterval(3600L);
        options.setAutomaticReconnect(true);
        options.setKeepAliveInterval(30);
        if (will != null) {
            MqttMessage message = new MqttMessage(will.payload().getBytes(StandardCharsets.UTF_8));
            message.setQos(QOS);
            message.setRetained(true);
            options.setWill(will.topic(), message);
        }
        if (username != null && password != null) {
            options.setUserName(username);
            options.setPassword(password.getBytes(StandardCharsets.UTF_8));
        }
        client.connect(options);
        for (String topic : topics) {
            client.subscribe(topic, QOS);
        }
        LOG.info("Collegato al broker {} ({})", name, client.getServerURI());
    }

    /** Pubblica con QoS 1; restituisce false se il broker non è raggiungibile (il chiamante decide se ritentare). */
    public boolean publish(String topic, String payload, boolean retained) {
        return publish(topic, payload, QOS, retained, null);
    }

    public boolean publish(String topic, String payload, int qos, boolean retained, Long expirySeconds) {
        MqttMessage message = new MqttMessage(payload.getBytes(StandardCharsets.UTF_8));
        message.setQos(qos);
        message.setRetained(retained);
        if (expirySeconds != null) {
            MqttProperties properties = new MqttProperties();
            properties.setMessageExpiryInterval(expirySeconds);
            message.setProperties(properties);
        }
        try {
            client.publish(topic, message);
            return true;
        } catch (MqttException e) {
            LOG.warn("Pubblicazione su {} non riuscita (broker {}): {}", topic, name, e.getMessage());
            return false;
        }
    }

    public boolean isConnected() {
        return client.isConnected();
    }

    /** Chiusura ordinata: il broker non pubblica il Last Will, quindi chi chiude pubblica prima l'assenza. */
    public void close() {
        try {
            if (client.isConnected()) {
                client.disconnect();
            }
            client.close();
        } catch (MqttException e) {
            LOG.debug("Chiusura del collegamento {}: {}", name, e.getMessage());
        }
    }

    @Override
    public void messageArrived(String topic, MqttMessage message) {
        String payload = new String(message.getPayload(), StandardCharsets.UTF_8);
        executor.execute(() -> onMessage.accept(topic, payload));
    }

    @Override
    public void connectComplete(boolean reconnect, String serverURI) {
        if (reconnect) {
            LOG.info("Riconnesso al broker {} ({})", name, serverURI);
            if (onConnect != null) {
                executor.execute(onConnect);
            }
        }
    }

    @Override
    public void disconnected(MqttDisconnectResponse disconnectResponse) {
        LOG.warn("Disconnesso dal broker {}: riconnessione automatica", name);
    }

    @Override
    public void mqttErrorOccurred(MqttException exception) {
        LOG.warn("Errore MQTT sul broker {}", name, exception);
    }

    @Override
    public void deliveryComplete(IMqttToken token) {
        // L'affidabilità verso il server è data dalle conferme applicative (PendingQueue), non dal PUBACK.
    }

    @Override
    public void authPacketArrived(int reasonCode, MqttProperties properties) {
        // Autenticazione estesa MQTT 5 non usata.
    }
}
