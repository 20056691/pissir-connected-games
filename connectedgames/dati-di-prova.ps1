# Dati di prova per Connected Games, creati attraverso le API dei servizi (come farebbero
# l'interfaccia web e i dispositivi edge), cosi' restano coerenti fra i sei database:
#   utenti con i quattro ruoli, profili, squadre, tipologie di gioco, locali, dispositivi edge,
#   giochi installati, circa quattro mesi di partite, tre tornei, una partita in corso, statistiche.
#
# Prerequisiti, dalla cartella connectedgames (dove va salvato questo file):
#   docker compose up -d      (PostgreSQL, Mosquitto centrale e broker locale dell'edge)
#   mvn package
#   avvia-servizi.cmd         (i sei servizi in esecuzione)
#
# Serve un amministratore di piattaforma gia' attivo: lo script chiede e-mail e password, oppure
# le si passa come parametri. Avvio, sempre dalla cartella connectedgames:
#   powershell -ExecutionPolicy Bypass -File dati-di-prova.ps1
#   powershell -ExecutionPolicy Bypass -File dati-di-prova.ps1 -AdminEmail tua@email.it
#
# Va eseguito una volta sola. Per ripartire da zero: chiudere i servizi, poi
#   docker compose down -v ; docker compose up -d
# riavviare i servizi e ricreare l'amministratore di piattaforma (si cancella anche lui).
# Funziona con Windows PowerShell 5.1 e con PowerShell 7. Password degli utenti di prova: Password123!
param(
    [string] $AdminEmail,
    [string] $AdminPassword
)

$ErrorActionPreference = 'Stop'
Set-Location $PSScriptRoot

$UserUrl = 'http://localhost:8081/api'
$GameUrl = 'http://localhost:8082/api'
$MatchUrl = 'http://localhost:8083/api'
$TournamentUrl = 'http://localhost:8084/api'
$StatisticsUrl = 'http://localhost:8085/api'
$EdgeUrl = 'http://localhost:8086/api'
$Password = 'Password123!'
$PartiteStoriche = 100
$GiorniDiStorico = 120
# Seme fisso: a ogni esecuzione su un database vuoto si ottengono gli stessi dati.
$caso = New-Object System.Random 2026

trap {
    Write-Host ''
    Write-Host "ERRORE: $($_.Exception.Message)" -ForegroundColor Red
    if ($_.ErrorDetails -and $_.ErrorDetails.Message) {
        Write-Host "Risposta del servizio: $($_.ErrorDetails.Message)" -ForegroundColor Red
    }
    exit 1
}

function Passo([string] $testo) {
    Write-Host ''
    Write-Host "== $testo" -ForegroundColor Cyan
}

function Ok([string] $testo) {
    Write-Host "   $testo" -ForegroundColor Green
}

# Chiamata REST con corpo JSON facoltativo e token facoltativo; restituisce la risposta gia' convertita.
# Un elenco JSON esce un elemento alla volta in entrambe le versioni di PowerShell (la 5.1 lo
# restituirebbe come oggetto unico): chi legge un elenco lo raccoglie con @(Chiama ...).
function Chiama([string] $metodo, [string] $url, $corpo = $null, [string] $token = $null) {
    $parametri = @{ Method = $metodo; Uri = $url; ContentType = 'application/json; charset=utf-8'; Headers = @{} }
    if ($token) {
        $parametri.Headers['Authorization'] = "Bearer $token"
    }
    if ($null -ne $corpo) {
        $parametri.Body = [System.Text.Encoding]::UTF8.GetBytes(($corpo | ConvertTo-Json -Depth 10))
    }
    Invoke-RestMethod @parametri | ForEach-Object { $_ }
}

function StatoHttp($errore) {
    if ($errore.Exception.Response) { return [int] $errore.Exception.Response.StatusCode }
    return 0
}

# Istante in formato ISO 8601 (UTC), come lo vogliono le API.
function Iso([DateTime] $istante) {
    $istante.ToUniversalTime().ToString("yyyy-MM-dd'T'HH:mm:ss.fff'Z'", [System.Globalization.CultureInfo]::InvariantCulture)
}

function Mescola($elenco) {
    $copia = @($elenco)
    for ($i = $copia.Count - 1; $i -gt 0; $i--) {
        $j = $caso.Next(0, $i + 1)
        $tmp = $copia[$i]; $copia[$i] = $copia[$j]; $copia[$j] = $tmp
    }
    return , $copia
}

# Due elementi diversi presi a caso dall'elenco.
function DueACaso($elenco) {
    $a = $caso.Next(0, $elenco.Count)
    do { $b = $caso.Next(0, $elenco.Count) } while ($b -eq $a)
    return @($elenco[$a], $elenco[$b])
}

# Sequenza degli eventi di gioco di una partita fra le postazioni 1 e 2 (senza istanti).
# Biliardino e air hockey: GOAL con valore = postazione che subisce (il punto va all'avversario).
# Freccette: BERSAGLIO (+10) e CENTRO (+50) con valore = postazione che tira.
function SequenzaEventi([string] $tipologia, [bool] $completa) {
    $eventi = @()
    if ($tipologia -eq 'Freccette') {
        foreach ($tiro in 1..16) {
            $tipo = 'BERSAGLIO'
            if ($caso.Next(0, 6) -eq 0) { $tipo = 'CENTRO' }
            $eventi += @{ tipo = $tipo; valore = [string] (1 + ($tiro % 2)) }
        }
    } else {
        $obiettivo = 7
        if ($tipologia -eq 'Biliardino') { $obiettivo = 6 }
        $vincitore = $caso.Next(1, 3)
        $perdente = 3 - $vincitore
        $punti = @()
        $punti += @($perdente) * $caso.Next(0, $obiettivo)
        $punti += @($vincitore) * ($obiettivo - 1)
        $punti = Mescola $punti
        $punti += $vincitore
        foreach ($chiSegna in $punti) {
            $eventi += @{ tipo = 'GOAL'; valore = [string] (3 - $chiSegna) }
        }
    }
    if (-not $completa) {
        $eventi = @($eventi[0..([Math]::Max(0, [int] ($eventi.Count / 3)))])
    }
    return , $eventi
}

# --------------------------------------------------------------------------------------------
Passo 'Controllo che i servizi rispondano'
$servizi = [ordered]@{
    'User Service (8081)'       = "$UserUrl/auth/providers"
    'Game Service (8082)'       = "$GameUrl/games"
    'Match Service (8083)'      = "$MatchUrl/matches"
    'Tournament Service (8084)' = "$TournamentUrl/tournaments"
    'Statistics Service (8085)' = "$StatisticsUrl/statistics/leaderboard"
    'Edge Service (8086)'       = "$EdgeUrl/edges/1/status"
}
foreach ($nome in $servizi.Keys) {
    try {
        Invoke-WebRequest -UseBasicParsing -Uri $servizi[$nome] -TimeoutSec 5 | Out-Null
    } catch {
        # Un 401 o un 404 va bene: il servizio e' acceso. Senza risposta, non lo e'.
        if ((StatoHttp $_) -eq 0) { throw "$nome non risponde: e' stato avviato?" }
    }
    Ok "$nome attivo"
}

# --------------------------------------------------------------------------------------------
Passo 'Accesso con il tuo amministratore di piattaforma'
if (-not $AdminEmail) { $AdminEmail = Read-Host '   E-mail' }
if (-not $AdminPassword) {
    $segreta = Read-Host '   Password' -AsSecureString
    $AdminPassword = [Runtime.InteropServices.Marshal]::PtrToStringBSTR([Runtime.InteropServices.Marshal]::SecureStringToBSTR($segreta))
}
$tok = @{}
$tok.piattaforma = (Chiama POST "$UserUrl/auth/login" @{ email = $AdminEmail; password = $AdminPassword }).token
$io = Chiama GET "$UserUrl/auth/validate" -token $tok.piattaforma
if ($io.role -ne 'PIATTAFORMA') { throw "L'account $AdminEmail non e' amministratore di piattaforma." }
Ok "accesso come $($io.username)"

$localiEsistenti = @(Chiama GET "$GameUrl/locales" -token $tok.piattaforma)
if ($localiEsistenti | Where-Object { $_.nome -eq 'Bar Centrale' }) {
    throw "I dati di prova sono gia' presenti. Per ricrearli: docker compose down -v ; docker compose up -d, riavvia i servizi e ricrea l'amministratore di piattaforma."
}

# --------------------------------------------------------------------------------------------
Passo 'Utenti: registrazione'
$amministratori = [ordered]@{
    gioco       = @{ username = 'gestoregioco'; email = 'admin.gioco@prova.it'; nome = 'Giorgio Gallo'; ruolo = 'GIOCO' }
    locale      = @{ username = 'gestorelocale'; email = 'admin.locale@prova.it'; nome = 'Lorenzo Riva'; ruolo = 'LOCALE' }
    circolo     = @{ username = 'gestorecircolo'; email = 'admin.circolo@prova.it'; nome = 'Carla Conti'; ruolo = 'LOCALE' }
}
$giocatori = [ordered]@{
    marco = 'Marco Bianchi'; giulia = 'Giulia Rossi'; luca = 'Luca Ferrari'; sara = 'Sara Colombo'
    paolo = 'Paolo Ricci'; elena = 'Elena Marino'; davide = 'Davide Greco'; chiara = 'Chiara Bruno'
}
$registrazioni = @()
foreach ($chiave in $amministratori.Keys) {
    $a = $amministratori[$chiave]
    $registrazioni += @{ username = $a.username; email = $a.email; nome = $a.nome }
}
foreach ($chiave in $giocatori.Keys) {
    $registrazioni += @{ username = $chiave; email = ($chiave + '@prova.it'); nome = $giocatori[$chiave] }
}
# Resta in attesa di attivazione: serve a provare l'attivazione dalla pagina Utenti.
$registrazioni += @{ username = 'nuovo.iscritto'; email = 'nuovo.iscritto@prova.it'; nome = 'Nicola Nuovo' }
foreach ($r in $registrazioni) {
    try {
        Chiama POST "$UserUrl/users" @{ username = $r.username; email = $r.email; password = $Password; nome = $r.nome } | Out-Null
        Ok "registrato $($r.username)"
    } catch {
        if ((StatoHttp $_) -ne 409) { throw }
        Ok "$($r.username) era gia' registrato"
    }
}

# --------------------------------------------------------------------------------------------
Passo 'Utenti: attivazione e ruoli (dalle API, come nella pagina Utenti)'
$id = @{}
foreach ($u in @(Chiama GET "$UserUrl/users" -token $tok.piattaforma)) {
    if ($u.email -notlike '*@prova.it' -or $u.id -eq $io.id) { continue }
    $id[$u.username] = $u.id
    if ($u.username -ne 'nuovo.iscritto' -and $u.stato -ne 'ATTIVO') {
        Chiama PUT "$UserUrl/users/$($u.id)/status" @{ stato = 'ATTIVO' } $tok.piattaforma | Out-Null
    }
}
foreach ($r in $registrazioni) {
    if (-not $id.ContainsKey($r.username)) {
        throw "Il nome utente $($r.username) e' gia' usato da un account che non e' di prova: cambialo in questo script."
    }
}
foreach ($chiave in 'gioco', 'locale', 'circolo') {
    $a = $amministratori[$chiave]
    Chiama PUT "$UserUrl/users/$($id[$a.username])/role" @{ role = $a.ruolo } $tok.piattaforma | Out-Null
}
Ok 'utenti attivati; ruoli GIOCO e LOCALE assegnati; nuovo.iscritto lasciato in attesa'

# Il login va fatto dopo l'assegnazione del ruolo: il ruolo e' scritto nel token.
foreach ($chiave in 'gioco', 'locale', 'circolo') {
    $tok[$chiave] = (Chiama POST "$UserUrl/auth/login" @{ email = $amministratori[$chiave].email; password = $Password }).token
}
foreach ($chiave in $giocatori.Keys) {
    $tok[$chiave] = (Chiama POST "$UserUrl/auth/login" @{ email = ($chiave + '@prova.it'); password = $Password }).token
}
Ok 'login eseguiti'

Chiama PUT "$UserUrl/users/$($id.marco)" @{ nome = $giocatori.marco; bio = 'Biliardino tutti i venerdi sera al Bar Centrale.'; statisticheVisibili = $true } $tok.marco | Out-Null
Chiama PUT "$UserUrl/users/$($id.chiara)" @{ nome = $giocatori.chiara; bio = 'Preferisco le freccette.'; statisticheVisibili = $false } $tok.chiara | Out-Null
Ok 'profili aggiornati (chiara nasconde le statistiche: in classifica appare anonima)'

# --------------------------------------------------------------------------------------------
Passo 'Tipologie di gioco (amministratore di gioco)'
$tipologie = @{}

function NuovaTipologia([string] $nome, [string] $descrizione, [int] $contendenti, $sensori, $attuatori, $regolamenti) {
    $t = Chiama POST "$GameUrl/game-types" @{ nome = $nome; descrizione = $descrizione; numeroContendenti = $contendenti } $tok.gioco
    if ($sensori) {
        Chiama PUT "$GameUrl/game-types/components" @{ gameTypeId = $t.gameTypeId; sensors = $sensori; actuators = $attuatori } $tok.gioco | Out-Null
    }
    $versione = 'nessuno: in preparazione'
    foreach ($regolamento in $regolamenti) {
        $pubblicata = Chiama PUT "$GameUrl/game-types/regulation" @{ gameTypeId = $t.gameTypeId; regolamento = ($regolamento | ConvertTo-Json -Depth 10 -Compress) } $tok.gioco
        $versione = "versione $($pubblicata.versioneRegolamento)"
    }
    Ok "$nome (tipologia $($t.gameTypeId)), regolamento $versione"
    return $t.gameTypeId
}

$porta = @{ tipo = 'GOAL'; descrizione = 'Sensore di porta'; obbligatorio = $true; emulato = $false }
$tabellone = @{ tipo = 'DISPLAY'; descrizione = 'Tabellone del punteggio'; emulato = $false }
$regoleGoal = @(@{ evento = 'GOAL'; delta = 1; destinatario = 'AVVERSARIO' })
$tipologie.Biliardino = NuovaTipologia 'Biliardino' 'Calcio balilla a due postazioni' 2 @($porta) @($tabellone) @(
    @{ punteggioIniziale = 0; regole = $regoleGoal; fine = @{ punteggio = 10 } },
    @{ punteggioIniziale = 0; regole = $regoleGoal; fine = @{ punteggio = 6 }; spareggio = 'PRIMO_A_SEGNARE' })
$tipologie.'Air hockey' = NuovaTipologia 'Air hockey' 'Tavolo ad aria con due porte' 2 @($porta) @($tabellone) @(
    @{ punteggioIniziale = 0; regole = $regoleGoal; fine = @{ punteggio = 7 }; spareggio = 'ULTIMO_A_SEGNARE' })
$tipologie.Freccette = NuovaTipologia 'Freccette' 'Bersaglio elettronico' 2 @(
    @{ tipo = 'BERSAGLIO'; descrizione = 'Settori del bersaglio'; obbligatorio = $true; emulato = $false },
    @{ tipo = 'CENTRO'; descrizione = 'Centro del bersaglio'; obbligatorio = $false; emulato = $false }) @($tabellone) @(
    @{ punteggioIniziale = 0; fine = @{ tiriPerGiocatore = 8 }; spareggio = 'ULTIMO_A_SEGNARE'
       regole = @(@{ evento = 'BERSAGLIO'; delta = 10; destinatario = 'STESSO' }, @{ evento = 'CENTRO'; delta = 50; destinatario = 'STESSO' }) })
$tipologie.Flipper = NuovaTipologia 'Flipper' 'In preparazione: sensori e regolamento da definire' 1 $null $null @()

# --------------------------------------------------------------------------------------------
Passo 'Locali e dispositivi edge (amministratore di piattaforma)'
$locali = [ordered]@{
    bar     = @{ nome = 'Bar Centrale'; indirizzo = 'Via Roma 1, Alessandria'; tipo = 'PUBBLICO'; admin = 'gestorelocale'; area = 'Piemonte'; edgeId = 901 }
    pub     = @{ nome = 'Pub La Botte'; indirizzo = 'Corso Cavour 12, Novara'; tipo = 'PUBBLICO'; admin = 'gestorelocale'; area = 'Piemonte'; edgeId = 902 }
    circolo = @{ nome = 'Circolo Aurora'; indirizzo = 'Viale Monza 40, Milano'; tipo = 'PRIVATO'; admin = 'gestorecircolo'; area = 'Lombardia'; edgeId = 903 }
}
foreach ($chiave in $locali.Keys) {
    $l = $locali[$chiave]
    $creato = Chiama POST "$GameUrl/locales" @{ nome = $l.nome; indirizzo = $l.indirizzo; tipo = $l.tipo; adminId = $id[$l.admin]; area = $l.area } $tok.piattaforma
    $l.localeId = $creato.localeId
    $l.credenziale = (Chiama POST "$EdgeUrl/edges" @{ edgeId = $l.edgeId; localeId = $l.localeId } $tok.piattaforma).credenziale
    Ok "$($l.nome) (locale $($l.localeId), $($l.tipo)), edge $($l.edgeId) registrato"
}

# --------------------------------------------------------------------------------------------
Passo 'Giochi installati (amministratori dei locali)'
$giochi = @(
    @{ locale = 'bar'; tipologia = 'Biliardino'; code = 'BIL-01'; label = 'Biliardino sala' },
    @{ locale = 'bar'; tipologia = 'Biliardino'; code = 'BIL-02'; label = 'Biliardino veranda' },
    @{ locale = 'bar'; tipologia = 'Freccette'; code = 'FRE-01'; label = 'Freccette' },
    @{ locale = 'pub'; tipologia = 'Biliardino'; code = 'BIL-01'; label = 'Biliardino' },
    @{ locale = 'pub'; tipologia = 'Air hockey'; code = 'AIR-01'; label = 'Air hockey' },
    @{ locale = 'pub'; tipologia = 'Freccette'; code = 'FRE-01'; label = 'Freccette' },
    @{ locale = 'circolo'; tipologia = 'Biliardino'; code = 'BIL-01'; label = 'Biliardino soci' },
    @{ locale = 'circolo'; tipologia = 'Air hockey'; code = 'AIR-01'; label = 'Air hockey' }
)
foreach ($g in $giochi) {
    $l = $locali[$g.locale]
    $installato = Chiama POST "$GameUrl/games" @{
        gameTypeId = $tipologie[$g.tipologia]; localeId = $l.localeId; edgeId = $l.edgeId; code = $g.code; label = $g.label
    } $tok[$l.admin.Replace('gestore', '')]
    $g.gameId = $installato.gameId
    Ok "$($l.nome): $($g.label) (gioco $($g.gameId))"
}
$giocoDi = @{}
foreach ($g in $giochi) { $giocoDi["$($g.locale)/$($g.code)"] = $g }

# --------------------------------------------------------------------------------------------
Passo 'Squadre (create dai capitani)'
$squadre = @(
    @{ nome = 'I Fulmini'; capitano = 'marco'; compagno = 'giulia' },
    @{ nome = 'Gli Squali'; capitano = 'luca'; compagno = 'sara' },
    @{ nome = 'Le Aquile'; capitano = 'paolo'; compagno = 'elena' },
    @{ nome = 'I Draghi'; capitano = 'davide'; compagno = 'chiara' }
)
foreach ($s in $squadre) {
    $creata = Chiama POST "$UserUrl/teams" @{ nome = $s.nome; playerIds = @($id[$s.compagno]) } $tok[$s.capitano]
    $s.teamId = $creata.teamId
    $s.playerIds = @($creata.playerIds)
    Ok "$($s.nome) (squadra $($s.teamId)): $($s.capitano) capitano, $($s.compagno)"
}

# --------------------------------------------------------------------------------------------
Passo 'Tornei (amministratore di piattaforma) e iscrizioni'
# Le iscrizioni di due tornei si chiudono fra poco: nel frattempo si caricano le partite passate,
# poi si genera il calendario e si giocano gli incontri.
$adesso = Get-Date
$fineIscrizioni = $adesso.AddSeconds(40)
$punteggi = 'VITTORIA=3;PAREGGIO=1;SCONFITTA=0'

function NuovoTorneo([string] $nome, [string] $modalita, $localiDelTorneo, [DateTime] $fineIsc, [DateTime] $inizio, [DateTime] $fine) {
    $t = Chiama POST "$TournamentUrl/tournaments" @{
        nome = $nome; gameTypeId = $tipologie.Biliardino; format = 'ROUND_ROBIN'; mode = $modalita
        localeIds = @($localiDelTorneo | ForEach-Object { $locali[$_].localeId })
        registrationStart = Iso $adesso.AddDays(-1); registrationEnd = Iso $fineIsc
        startDate = Iso $inizio; endDate = Iso $fine
        scoringCriteria = $punteggi; tiebreakCriteria = 'SCONTRO_DIRETTO;DIFFERENZA_RETI'; maxPartecipanti = 8
    } $tok.piattaforma
    return $t.tournamentId
}

$torneoAutunno = NuovoTorneo "Torneo d'autunno" 'INDIVIDUALE' @('bar') $fineIscrizioni $fineIscrizioni $adesso.AddDays(30)
foreach ($g in 'marco', 'giulia', 'luca', 'sara') {
    Chiama POST "$TournamentUrl/tournaments/$torneoAutunno/registrations" @{ participantId = $id[$g]; tipo = 'INDIVIDUALE' } $tok[$g] | Out-Null
}
Ok "Torneo d'autunno (torneo $torneoAutunno): 4 iscritti, restera' in corso"

$torneoCoppa = NuovoTorneo 'Coppa La Botte' 'INDIVIDUALE' @('pub') $fineIscrizioni $fineIscrizioni $adesso.AddDays(30)
foreach ($g in 'paolo', 'elena', 'davide') {
    Chiama POST "$TournamentUrl/tournaments/$torneoCoppa/registrations" @{ participantId = $id[$g]; tipo = 'INDIVIDUALE' } $tok[$g] | Out-Null
}
Ok "Coppa La Botte (torneo $torneoCoppa): 3 iscritti, verra' giocata e chiusa"

$torneoNatale = NuovoTorneo 'Coppa di Natale a squadre' 'SQUADRE' @('bar', 'pub') $adesso.AddDays(30) $adesso.AddDays(35) $adesso.AddDays(60)
foreach ($s in $squadre[0..1]) {
    Chiama POST "$TournamentUrl/tournaments/$torneoNatale/registrations" @{ participantId = $s.teamId; tipo = 'SQUADRA' } $tok[$s.capitano] | Out-Null
}
Ok "Coppa di Natale a squadre (torneo $torneoNatale): iscrizioni aperte, iscritte I Fulmini e Gli Squali"

# --------------------------------------------------------------------------------------------
Passo "Partite degli ultimi $GiorniDiStorico giorni, sincronizzate dagli edge come partite offline"
$nomiGiocatori = @($giocatori.Keys)
$inizioStorico = (Get-Date).Date.AddDays(-$GiorniDiStorico)
$terminate = 0
$annullate = 0
for ($n = 0; $n -lt $PartiteStoriche; $n++) {
    $g = $giochi[$caso.Next(0, $giochi.Count)]
    $l = $locali[$g.locale]
    # Un giorno diverso per ogni partita: nessuna coincide con un'altra sullo stesso gioco.
    $giorno = [int] [Math]::Floor($n * $GiorniDiStorico / $PartiteStoriche)
    $inizio = $inizioStorico.AddDays($giorno).AddHours($caso.Next(15, 23)).AddMinutes($caso.Next(0, 60))
    $durata = $caso.Next(360, 900)
    if ($g.tipologia -eq 'Freccette') { $durata = $caso.Next(600, 1200) }
    $stato = 'TERMINATA'
    if ($n % 20 -eq 7) { $stato = 'ANNULLATA' }

    if ($caso.Next(0, 5) -eq 0) {
        $modalita = 'SQUADRE'
        $partecipanti = @(DueACaso $squadre | ForEach-Object { @{ participantId = $_.teamId; playerIds = $_.playerIds } })
    } else {
        $modalita = 'INDIVIDUALE'
        $partecipanti = @(DueACaso $nomiGiocatori | ForEach-Object { @{ participantId = $id[$_] } })
    }

    $sequenza = SequenzaEventi $g.tipologia ($stato -eq 'TERMINATA')
    $eventi = @()
    for ($k = 0; $k -lt $sequenza.Count; $k++) {
        $istante = $inizio.AddSeconds([int] [Math]::Floor(($k + 1) * $durata / ($sequenza.Count + 1)))
        $eventi += @{ timestamp = Iso $istante; sequenceNumber = $k + 1; tipo = $sequenza[$k].tipo; valore = $sequenza[$k].valore }
    }
    Chiama POST "$MatchUrl/matches/import" @{
        gameId = $g.gameId; modalita = $modalita; dataOra = Iso $inizio; durata = $durata; stato = $stato
        partecipanti = $partecipanti; events = $eventi
    } $l.credenziale | Out-Null
    if ($stato -eq 'TERMINATA') { $terminate++ } else { $annullate++ }
    if (($n + 1) % 25 -eq 0) { Ok "$($n + 1) partite caricate" }
}
Ok "$terminate partite terminate e $annullate annullate, fra giocatori singoli e squadre"

# --------------------------------------------------------------------------------------------
Passo 'Calendari e incontri di torneo'
$attesa = [int] [Math]::Ceiling(($fineIscrizioni - (Get-Date)).TotalSeconds) + 2
if ($attesa -gt 0) {
    Ok "attendo $attesa secondi la chiusura delle iscrizioni..."
    Start-Sleep -Seconds $attesa
}

# Partita di torneo dal vivo: avvio, eventi inviati dall'edge del gioco con la sua credenziale, fine.
function GiocaIncontro($incontro, $gioco) {
    $l = $locali[$gioco.locale]
    $partita = Chiama POST "$MatchUrl/matches" @{
        gameId = $gioco.gameId; modalita = 'INDIVIDUALE'; participantIds = @($incontro.contenderIds); incontroId = $incontro.idIncontro
    } $tok.locale
    $numero = 0
    foreach ($e in (SequenzaEventi $gioco.tipologia $true)) {
        Start-Sleep -Milliseconds 150
        $numero++
        Chiama POST "$MatchUrl/matches/$($partita.idPartita)/events" @{
            timestamp = Iso (Get-Date); sequenceNumber = $numero; tipo = $e.tipo; valore = $e.valore
        } $l.credenziale | Out-Null
    }
    $finita = Chiama POST "$MatchUrl/matches/$($partita.idPartita)/end" -token $l.credenziale
    Ok "incontro $($incontro.idIncontro): partita $($finita.idPartita) terminata $($finita.risultato)"
}

function MostraClassifica($torneo) {
    $classifica = Chiama GET "$TournamentUrl/tournaments/$torneo/ranking" -token $tok.piattaforma
    foreach ($riga in @($classifica.entries)) {
        Ok "   $($riga.position). $($riga.participantName): $($riga.points) punti"
    }
}

$calendarioAutunno = @(Chiama POST "$TournamentUrl/tournaments/$torneoAutunno/schedule" -token $tok.piattaforma)
Ok "Torneo d'autunno: calendario di $($calendarioAutunno.Count) incontri, se ne giocano 3"
foreach ($incontro in $calendarioAutunno[0..2]) { GiocaIncontro $incontro $giocoDi['bar/BIL-02'] }
MostraClassifica $torneoAutunno
$nomeDi = @{}
foreach ($nome in $id.Keys) { $nomeDi["$($id[$nome])"] = $nome }
$daGiocare = @($calendarioAutunno[3..($calendarioAutunno.Count - 1)] | ForEach-Object {
    "$($_.idIncontro) ($(@($_.contenderIds | ForEach-Object { $nomeDi["$_"] }) -join ' contro '))"
}) -join ', '

$calendarioCoppa = @(Chiama POST "$TournamentUrl/tournaments/$torneoCoppa/schedule" -token $tok.piattaforma)
Ok "Coppa La Botte: calendario di $($calendarioCoppa.Count) incontri, si giocano tutti"
foreach ($incontro in $calendarioCoppa) { GiocaIncontro $incontro $giocoDi['pub/BIL-01'] }
$chiuso = Chiama POST "$TournamentUrl/tournaments/$torneoCoppa/close" -token $tok.piattaforma
Ok "Coppa La Botte: torneo $($chiuso.state)"
MostraClassifica $torneoCoppa

# --------------------------------------------------------------------------------------------
Passo 'Una partita in corso e un gioco in manutenzione'
$bil01 = $giocoDi['bar/BIL-01']
$inCorso = Chiama POST "$MatchUrl/matches" @{ gameId = $bil01.gameId; modalita = 'INDIVIDUALE'; participantIds = @($id.marco, $id.chiara) } $tok.marco
$numero = 0
foreach ($valore in '2', '1', '2') {
    Start-Sleep -Milliseconds 300
    $numero++
    Chiama POST "$MatchUrl/matches/$($inCorso.idPartita)/events" @{
        timestamp = Iso (Get-Date); sequenceNumber = $numero; tipo = 'GOAL'; valore = $valore
    } $locali.bar.credenziale | Out-Null
}
Ok "partita $($inCorso.idPartita) in corso al Bar Centrale (marco contro chiara, 2-1)"
$fre = $giocoDi['pub/FRE-01']
Chiama PATCH "$GameUrl/games/$($fre.gameId)/state" @{ stato = 'MANUTENZIONE' } $tok.locale | Out-Null
Ok 'Pub La Botte: Freccette in manutenzione'

# --------------------------------------------------------------------------------------------
Passo 'Statistiche'
Chiama POST "$StatisticsUrl/statistics/recalculate" -token $tok.piattaforma | Out-Null
$globali = Chiama GET "$StatisticsUrl/statistics/global" -token $tok.piattaforma
Ok "ricalcolate: $($globali.metrics | ConvertTo-Json -Compress)"

# --------------------------------------------------------------------------------------------
Passo 'Fatto. Accessi (password degli utenti di prova: Password123!)'
Write-Host "   $AdminEmail   il tuo amministratore di piattaforma, con la sua password"
Write-Host '   admin.gioco@prova.it         amministratore di gioco'
Write-Host '   admin.locale@prova.it        amministratore di Bar Centrale e Pub La Botte'
Write-Host '   admin.circolo@prova.it       amministratore di Circolo Aurora (locale privato)'
Write-Host '   marco@prova.it, giulia@, luca@, sara@, paolo@, elena@, davide@, chiara@prova.it   giocatori'
Write-Host '   nuovo.iscritto@prova.it      in attesa: attivalo dalla pagina Utenti'
Write-Host ''
Write-Host '   Da sapere, nell''interfaccia web:'
Write-Host "   - squadre: dal Profilo, ""Apri per codice"" con i codici $(@($squadre | ForEach-Object { $_.teamId }) -join ', ')"
Write-Host "   - dispositivi edge: ""Consulta un dispositivo"" con i codici 901, 902, 903"
Write-Host "   - Torneo d'autunno, da giocare sul Biliardino veranda del Bar Centrale (campo ""Incontro di torneo""):"
Write-Host "     $daGiocare"
Write-Host "   - partita $($inCorso.idPartita): per il simulatore, incolla questa credenziale dell'edge 901:"
Write-Host "     $($locali.bar.credenziale)"
Write-Host '   - dispositivo edge del Bar Centrale con sensori e display emulati (via MQTT, broker locale sulla porta 1884):'
Write-Host "       .\avvia-edge.cmd $($locali.bar.edgeId) $($locali.bar.localeId) $($giocoDi['bar/BIL-02'].gameId)"
Write-Host "     poi avvia dalla web-app una partita sul Biliardino veranda (gioco $($giocoDi['bar/BIL-02'].gameId)) e segna con a / b nell'emulatore"
Write-Host ''
Write-Host 'Dati di prova creati senza errori.' -ForegroundColor Green
