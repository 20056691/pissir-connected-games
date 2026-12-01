package it.uniupo.pissir.connectedgames.device;

import org.eclipse.paho.mqttv5.common.MqttException;

import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * Avvio del dispositivo edge: si collega al broker locale (dispositivi di campo) e al broker
 * centrale (Edge Service), poi elabora tutti i messaggi su un solo thread.
 *
 * <p>Variabili d'ambiente:
 * <ul>
 *   <li>{@code EDGE_ID}, {@code LOCALE_ID}: obbligatori, come registrati con {@code POST /edges};</li>
 *   <li>{@code CENTRAL_BROKER_URL} (predefinito {@code tcp://localhost:1883});</li>
 *   <li>{@code LOCAL_BROKER_URL} (predefinito {@code tcp://localhost:1884});</li>
 *   <li>{@code EDGE_CREDENTIAL}: facoltativa, password MQTT con username {@code edge-{id}}; il broker
 *       di sviluppo è anonimo e non la richiede.</li>
 * </ul>
 */
public final class EdgeDeviceApplication {

    static {
        System.setProperty("org.slf4j.simpleLogger.showDateTime", "true");
        System.setProperty("org.slf4j.simpleLogger.dateTimeFormat", "HH:mm:ss");
        System.setProperty("org.slf4j.simpleLogger.showThreadName", "false");
        System.setProperty("org.slf4j.simpleLogger.showShortLogName", "true");
    }

    private EdgeDeviceApplication() {
    }

    public static void main(String[] args) throws MqttException {
        long edgeId = requiredLong("EDGE_ID");
        long localeId = requiredLong("LOCALE_ID");
        String centralUrl = env("CENTRAL_BROKER_URL", "tcp://localhost:1883");
        String localUrl = env("LOCAL_BROKER_URL", "tcp://localhost:1884");
        String credential = System.getenv("EDGE_CREDENTIAL");

        ScheduledExecutorService executor = Executors.newSingleThreadScheduledExecutor();
        EdgeDevice device = new EdgeDevice(edgeId, localeId);
        MqttLink local = new MqttLink("locale", localUrl, "edge-" + edgeId + "-app", executor, device::onLocalMessage, null);
        MqttLink central = new MqttLink("centrale", centralUrl, "edge-" + edgeId, executor, device::onCentralMessage,
                device::onCentralConnected);
        device.attach(central, local);

        // Prima il broker locale, così le viste dei display si pubblicano appena arriva la configurazione.
        local.connect(null, null, null, EdgeDevice.localTopics());
        central.connect(device.will(), "edge-" + edgeId, credential, device.centralTopics());
        executor.execute(device::onCentralConnected);
        executor.scheduleAtFixedRate(device::tick, 1, 1, TimeUnit.SECONDS);

        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try {
                executor.submit(device::shutdown).get(3, TimeUnit.SECONDS);
            } catch (Exception e) {
                // In chiusura: se non si riesce, al broker resta il Last Will.
            }
            executor.shutdownNow();
            central.close();
            local.close();
        }));
        System.out.println("Edge " + edgeId + " del locale " + localeId + " in esecuzione (Ctrl+C per uscire).");
    }

    private static long requiredLong(String name) {
        String value = System.getenv(name);
        if (value == null || !value.trim().matches("\\d+")) {
            throw new IllegalStateException("Imposta la variabile d'ambiente " + name
                    + " (es. EDGE_ID=901 e LOCALE_ID, come stampati da dati-di-prova.ps1).");
        }
        return Long.parseLong(value.trim());
    }

    private static String env(String name, String defaultValue) {
        String value = System.getenv(name);
        return value == null || value.isBlank() ? defaultValue : value;
    }
}
