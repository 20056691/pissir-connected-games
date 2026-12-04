# Connected Games Platform

Piattaforma per la gestione di giochi connessi, partite, tornei e statistiche. Questo README è una guida operativa per scaricare il progetto, avviare l'ambiente locale e provare il flusso di gioco tramite Edge Device e FieldEmulator.

Per requisiti, architettura, diagrammi e scelte progettuali consulta la [relazione tecnica](docs/relazione/PISSIR_Relazione.pdf).

## Autori

| Nome e cognome | Matricola |
|---|---|
| Simone Donati | 20043972 |
| Gabriele Levati | 20056691 |

**PISSIR – Anno Accademico 2025/2026**.\
**Università:** Università del Piemonte Orientale (UPO) 

## Avvio rapido

L'ambiente di sviluppo è pensato per **Windows**, **PowerShell**, **Java 17**, **Maven** e **Docker Desktop**.

In sintesi:

1. Clona il repository.
2. Avvia Docker Desktop.
3. Avvia PostgreSQL e i due broker MQTT con Docker Compose.
4. Compila i moduli Maven.
5. Avvia i microservizi e la Web App.
6. Crea il primo amministratore e carica i dati dimostrativi.
7. Avvia Edge Device e FieldEmulator.

## 1. Prerequisiti

Installa e avvia:

- **Git**, per clonare il repository.
- **JDK 17**, non soltanto il JRE.
- **Apache Maven**.
- **Docker Desktop** con Docker Compose v2.
- **PowerShell 5.1 o successivo**.

Verifica da PowerShell:

```powershell
java -version
javac -version
mvn -version
docker --version
docker compose version
```

Controlla che Java sia versione 17 e che Docker Desktop sia avviato. Puoi verificare lo stato del motore Docker con:

```powershell
docker info
```

## 2. Clona il repository

Apri PowerShell nella cartella in cui vuoi scaricare il progetto ed esegui:

```powershell
git clone https://github.com/20056691/pissir-connected-games.git
cd .\pissir-connected-games
```

La struttura principale è:

```text
pissir-connected-games/
├── README.md
├── docs/
│   ├── relazione/
│   ├── architecture/
│   ├── api/
│   └── mqtt/
└── connectedgames/
    ├── pom.xml
    ├── docker-compose.yml
    ├── avvia-servizi.cmd
    ├── avvia-edge.cmd
    ├── dati-di-prova.ps1
    ├── db/
    ├── mosquitto/
    ├── infrastructure/
    ├── user-service/
    ├── game-service/
    ├── match-service/
    ├── tournament-service/
    ├── statistics-service/
    ├── edge-service/
    ├── edge-device/
    └── web-app/
```

I comandi successivi vanno eseguiti dalla cartella `connectedgames`, salvo diversa indicazione.

## 3. Avvia l'infrastruttura

Apri Docker Desktop e attendi che Docker Engine risulti in esecuzione. Da PowerShell:

```powershell
cd .\connectedgames
docker compose up -d
docker compose ps
```

Docker Compose avvia:

- PostgreSQL 16;
- broker MQTT centrale;
- broker MQTT locale.

Gli script SQL in `connectedgames/db/` creano i sei database logici durante la prima inizializzazione del volume PostgreSQL.

Per controllare i log:

```powershell
docker compose logs -f postgres
docker compose logs -f mosquitto
docker compose logs -f mosquitto-edge
```

Le porte locali utilizzate sono:

| Componente | Porta |
|---|---:|
| Web App | `8080` |
| User Service | `8081` |
| Game Service | `8082` |
| Match Service | `8083` |
| Tournament Service | `8084` |
| Statistics Service | `8085` |
| Edge Service | `8086` |
| PostgreSQL | `5432` |
| MQTT centrale | `1883` |
| MQTT centrale WebSocket | `9001` |
| MQTT locale | `1884` |

Prima dell'avvio assicurati che queste porte non siano già occupate da altri processi.

## 4. Compila il progetto

Dalla cartella `connectedgames` esegui:

```powershell
mvn clean verify
```

Maven compila i moduli del progetto e crea i JAR necessari all'avvio. Se nel checkout non sono presenti test automatici, Maven esegue comunque le fasi di compilazione e packaging previste dal progetto.

## 5. Avvia microservizi e Web App

Sempre dalla cartella `connectedgames`:

```powershell
.\avvia-servizi.cmd
```

Lo script apre finestre separate per i sei microservizi e per la Web App. Attendi qualche secondo che i processi completino l'inizializzazione.

Apri quindi il browser all'indirizzo:

**http://localhost:8080**

Lo script imposta una chiave JWT di sviluppo se `JWT_SECRET` non è già definita nell'ambiente. Non utilizzare la chiave predefinita per deployment diversi da quello locale.

## 6. Crea il primo amministratore di piattaforma

Questa operazione serve soltanto al primo avvio su un database vuoto. Lo script dei dati dimostrativi richiede un account con ruolo `PIATTAFORMA` e stato `ATTIVO`; il progetto non crea automaticamente questo primo amministratore.

1. Apri la Web App su [http://localhost:8080](http://localhost:8080) e registra un account con il tuo indirizzo e-mail.
2. Dalla cartella `connectedgames`, apri una sessione PostgreSQL:

```powershell
docker compose exec postgres psql -U pissir -d user_service
```

3. Nel prompt `psql`, assegna all'account appena registrato il ruolo e lo stato necessari, sostituendo l'indirizzo e-mail:

```sql
UPDATE utente
SET ruolo = 'PIATTAFORMA',
    stato = 'ATTIVO'
WHERE lower(email) = lower('tuo-indirizzo@example.com');
```

4. Verifica il risultato:

```sql
SELECT id, username, email, ruolo, stato
FROM utente
WHERE lower(email) = lower('tuo-indirizzo@example.com');
```

Il ruolo deve risultare `PIATTAFORMA` e lo stato `ATTIVO`. Esci da `psql` con:

```text
\q
```

Ora puoi accedere alla Web App con l'account appena attivato.

## 7. Carica i dati dimostrativi

Lo script prepara utenti di prova, locali, tipologie di gioco, sensori, attuatori, giochi installati, dispositivi Edge, partite, tornei e statistiche.

Dalla cartella `connectedgames` esegui:

```powershell
.\dati-di-prova.ps1 -AdminEmail "tuo-indirizzo@example.com"
```

Lo script richiede la password dell'amministratore. Se PowerShell blocca l'esecuzione dello script per la policy locale, puoi avviarlo così:

```powershell
powershell -ExecutionPolicy Bypass -File .\dati-di-prova.ps1 -AdminEmail "tuo-indirizzo@example.com"
```

**Esegui lo script una sola volta su un database vuoto.** Se i dati dimostrativi sono già presenti, lo script interrompe l'esecuzione per evitare duplicazioni.

Gli account di prova creati dallo script utilizzano la password:

```text
Password123!
```

Al termine, lo script stampa il comando `avvia-edge.cmd` completo degli identificativi generati per il dispositivo Edge, il locale e il gioco dimostrativo. **Copia il comando stampato: gli identificativi non vanno indovinati né sostituiti con quelli di esempio.**

## 8. Avvia Edge Device e FieldEmulator

Esegui il comando fornito alla fine dello script. La sintassi generale è:

```powershell
.\avvia-edge.cmd EDGE_ID LOCALE_ID [GAME_ID]
```

Lo script apre due finestre:

- **Edge Device**, che si collega al broker MQTT centrale e a quello locale;
- **FieldEmulator**, che simula i sensori e visualizza le viste pubblicate dall'Edge.

Quando l'Edge è avviato e configurato, apri la Web App e avvia una partita su uno dei giochi associati. Nella finestra del FieldEmulator puoi utilizzare:

| Comando | Azione |
|---|---|
| `a` oppure `b` | Genera un evento dal primo sensore per la postazione A o B. |
| `2 a` oppure `2 b` | Genera un evento dal secondo sensore per la postazione indicata. |
| `l` | Mostra giochi e sensori disponibili. |
| `g <GAME_ID>` | Seleziona un altro gioco pubblicato dall'Edge. |
| `q` | Termina il FieldEmulator. |

Il tipo di evento e il suo effetto sul punteggio dipendono dalla configurazione del gioco e dal sensore selezionato.

## 9. Arresta l'ambiente

Per fermare i container mantenendo i dati persistenti:

```powershell
docker compose down
```

Per arrestare i container ed eliminare anche i volumi, inclusi i database e la persistenza dei broker:

```powershell
docker compose down -v
```

**Attenzione:** `docker compose down -v` cancella i dati. Per ripartire da zero dovrai inizializzare nuovamente i database, avviare i servizi, ricreare il primo amministratore ed eseguire di nuovo lo script dimostrativo.

I processi Java vengono avviati in finestre separate: per arrestarli, utilizza `Ctrl+C` nelle rispettive finestre oppure chiudile.

## Problemi comuni

| Problema | Controllo / soluzione |
|---|---|
| `docker compose` non si avvia | Apri Docker Desktop e attendi che Docker Engine sia attivo; verifica con `docker info`. |
| Porta già occupata | Individua il processo che utilizza la porta e arrestalo, oppure modifica la configurazione delle porte. |
| Errore di connessione a PostgreSQL | Controlla `docker compose ps` e `docker compose logs postgres`. Verifica che il container sia pronto. |
| I database o le tabelle non esistono | Gli script SQL vengono eseguiti solo alla prima creazione del volume. Su un ambiente locale sacrificabile, ricrea il volume con `docker compose down -v` e poi `docker compose up -d`. |
| Lo script segnala che un JAR manca | Torna in `connectedgames` ed esegui `mvn clean verify`. |
| Lo script demo non riesce ad autenticarsi | Verifica che tutti i servizi siano avviati e che l'account inserito sia `PIATTAFORMA` e `ATTIVO`. |
| Edge Device non riceve la configurazione | Verifica che l'Edge sia stato registrato dallo script demo e che gli ID passati ad `avvia-edge.cmd` siano quelli stampati dallo script. Controlla i log dei due broker. |

## Documentazione tecnica

Il README descrive come eseguire il progetto. Per approfondire il funzionamento del sistema consulta:

- **Relazione tecnica:** `docs/relazione/RelazioneTecnica.pdf`.
- **Contratti REST (OpenAPI):** `docs/api/`.
- **Contratti MQTT (AsyncAPI):** `docs/mqtt/`.
- **Diagrammi e viste architetturali:** `docs/architecture/`.

---

**PISSIR – Connected Games Platform · Anno Accademico 2025/2026**
