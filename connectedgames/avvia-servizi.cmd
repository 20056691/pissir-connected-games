@echo off
rem Avvia i sei microservizi e l'interfaccia web, ognuno nella sua finestra.
rem Prerequisiti, dalla cartella connectedgames:
rem   docker compose up -d     (PostgreSQL, broker MQTT centrale e broker locale dell'edge)
rem   mvn package              (crea i jar in */target)
rem Per fermare tutto basta chiudere le finestre.
cd /d "%~dp0"

rem Chiave condivisa per firmare e verificare i JWT: la stessa per tutti i servizi (almeno 32 caratteri).
if "%JWT_SECRET%"=="" set "JWT_SECRET=connectedgames-chiave-di-sviluppo-lunga-almeno-32-caratteri"

rem Accesso con Google
if exist "%~dp0oidc-google.cmd" call "%~dp0oidc-google.cmd"

for %%s in (user-service game-service match-service tournament-service edge-service statistics-service web-app) do (
    if not exist "%%s\target\%%s.jar" (
        echo Manca %%s\target\%%s.jar: esegui prima "mvn package" nella cartella connectedgames.
        exit /b 1
    )
)

start "user-service :8081" cmd /k java -jar user-service\target\user-service.jar
start "game-service :8082" cmd /k java -jar game-service\target\game-service.jar
start "match-service :8083" cmd /k java -jar match-service\target\match-service.jar
start "tournament-service :8084" cmd /k java -jar tournament-service\target\tournament-service.jar
start "statistics-service :8085" cmd /k java -jar statistics-service\target\statistics-service.jar
start "edge-service :8086" cmd /k java -jar edge-service\target\edge-service.jar
start "web-app :8080" cmd /k java -jar web-app\target\web-app.jar

echo Servizi avviati in finestre separate. Interfaccia web: http://localhost:8080 (pronta dopo qualche secondo)
