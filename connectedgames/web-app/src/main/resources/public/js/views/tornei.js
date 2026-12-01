// Tornei: elenco, creazione, iscrizione, calendario, classifica e chiusura (UC-26 → UC-31).
import { del, get, memoria, post, put, riempiNomi } from '../api.js';
import {
  alClic, alInvio, avviso, badge, caricamento, daCampoData, dataOra, finestra, html, mostra, numero, opzioni,
  perCampoData, vuoto,
} from '../ui.js';

const pubblicata = (t) => t.versioneRegolamento != null && (t.sensors || []).some((x) => x.obbligatorio);
const modalita = (m) => (m === 'SQUADRE' ? 'Squadre' : 'Giocatori singoli');

export async function tornei(vista, s) {
  mostra(vista, caricamento());
  const [elenco, elencoTipologie, elencoLocali] = await Promise.all([get('/tournaments'), get('/game-types'), get('/locales')]);
  const tipologiePerId = new Map(elencoTipologie.map((t) => [t.gameTypeId, t]));

  mostra(vista, html`
    <div class="testata"><div><h1>Tornei</h1>
      <p class="sottotitolo">Gironi all'italiana fra giocatori o squadre, in uno o più locali.</p></div>
      ${s.role === 'PIATTAFORMA' ? html`<button class="primario" type="button" data-azione="nuovo">Nuovo torneo</button>` : ''}</div>
    ${elenco.length ? html`<div class="tabella-contenitore"><table>
      <tr><th>Nome</th><th>Tipologia</th><th>Modalità</th><th>Iscrizioni</th><th>Svolgimento</th><th>Stato</th></tr>
      ${[...elenco].reverse().map((t) => html`<tr class="cliccabile" data-azione="apri" data-id="${t.tournamentId}">
        <td><b>${t.name}</b></td><td>${(tipologiePerId.get(t.gameTypeId) || {}).nome || t.gameTypeId}</td>
        <td>${modalita(t.mode)}</td><td>${dataOra(t.registrationStart)} → ${dataOra(t.registrationEnd)}</td>
        <td>${dataOra(t.startDate)} → ${dataOra(t.endDate)}</td><td>${badge(t.state)}</td></tr>`)}
    </table></div>` : vuoto('Nessun torneo in programma.')}`);

  alClic(vista, {
    apri: ({ id }) => { location.hash = `#/tornei/${id}`; },
    nuovo: () => nuovoTorneo(elencoTipologie, elencoLocali),
  });
}

function nuovoTorneo(elencoTipologie, elencoLocali) {
  const idonee = elencoTipologie.filter((t) => pubblicata(t) && t.numeroContendenti === 2);
  const attivi = elencoLocali.filter((l) => l.stato === 'ATTIVO');
  const tra = (giorni) => perCampoData(new Date(Date.now() + giorni * 86400000).toISOString());
  finestra('Nuovo torneo', html`
    <form class="modulo">
      <label>Nome <input name="nome" required maxlength="100" placeholder="Coppa d'autunno"></label>
      <div class="due-colonne">
        <label>Tipologia di gioco <select name="gameTypeId" required>
          ${opzioni(idonee, (t) => t.gameTypeId, (t) => t.nome, '')}</select>
          <span class="aiuto">Solo tipologie pubblicate a 2 contendenti.</span></label>
        <label>Modalità <select name="mode"><option value="INDIVIDUALE">Giocatori singoli</option>
          <option value="SQUADRE">Squadre</option></select></label>
      </div>
      <div><b>Locali partecipanti</b>
        ${attivi.length ? attivi.map((l) => html`<label class="spunta"><input type="checkbox" name="locale" value="${l.localeId}"> ${l.nome}</label>`)
          : html`<p class="tenue">Nessun locale attivo.</p>`}
        <span class="aiuto">Ogni locale deve avere almeno un gioco della tipologia.</span></div>
      <div class="due-colonne">
        <label>Apertura iscrizioni <input name="registrationStart" type="datetime-local" required value="${tra(0)}"></label>
        <label>Chiusura iscrizioni <input name="registrationEnd" type="datetime-local" required value="${tra(7)}"></label>
        <label>Inizio torneo <input name="startDate" type="datetime-local" required value="${tra(8)}"></label>
        <label>Fine torneo <input name="endDate" type="datetime-local" required value="${tra(38)}"></label>
      </div>
      <label>Posti disponibili <input name="maxPartecipanti" type="number" min="2" placeholder="Nessun limite"></label>
      <label>Punti in classifica <input name="scoringCriteria" required value="VITTORIA=3;PAREGGIO=1;SCONFITTA=0"></label>
      <label>Criteri di spareggio <input name="tiebreakCriteria" value="SCONTRO_DIRETTO;DIFFERENZA_RETI;PUNTI_FATTI">
        <span class="aiuto">In ordine, fra SCONTRO_DIRETTO, DIFFERENZA_RETI e PUNTI_FATTI.</span></label>
      <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
        <button class="primario" type="submit" ${idonee.length ? '' : 'disabled'}>Crea il torneo</button></div>
    </form>`, (corpo, chiudi) => {
    const modulo = corpo.querySelector('form');
    alInvio(modulo, async (dati) => {
      const localeIds = [...modulo.querySelectorAll('[name="locale"]:checked')].map((c) => Number(c.value));
      if (!localeIds.length) throw new Error('Scegli almeno un locale.');
      const t = await post('/tournaments', {
        nome: dati.nome, gameTypeId: Number(dati.gameTypeId), format: 'ROUND_ROBIN', mode: dati.mode, localeIds,
        registrationStart: daCampoData(dati.registrationStart), registrationEnd: daCampoData(dati.registrationEnd),
        startDate: daCampoData(dati.startDate), endDate: daCampoData(dati.endDate),
        scoringCriteria: dati.scoringCriteria, tiebreakCriteria: dati.tiebreakCriteria || null,
        maxPartecipanti: dati.maxPartecipanti,
      });
      chiudi();
      avviso('Torneo creato.');
      location.hash = `#/tornei/${t.tournamentId}`;
    });
  });
}

export async function torneo(vista, s, id) {
  mostra(vista, caricamento());
  const chiaveIscrizioni = `cg.iscrizioni.${s.id}`;
  const chiaveCalendario = `cg.calendario.${id}`;

  async function disegna() {
    const [t, elencoTipologie, elencoLocali, classifica] = await Promise.all([
      get(`/tournaments/${id}`), get('/game-types'), get('/locales'), get(`/tournaments/${id}/ranking`).catch(() => null),
    ]);
    const tipologia = elencoTipologie.find((x) => x.gameTypeId === t.gameTypeId);
    const nomiLocali = new Map(elencoLocali.map((l) => [l.localeId, l.nome]));
    const iscrizione = memoria.leggi(chiaveIscrizioni, {})[id];
    const calendario = memoria.leggi(chiaveCalendario, null);
    const voci = (classifica && classifica.entries) || [];
    const giocatore = !s.role;

    mostra(vista, html`
      <div class="testata"><div><a href="#/tornei">← Tornei</a><h1>${t.name}</h1>
        <p class="sottotitolo">${tipologia ? tipologia.nome : ''} · ${modalita(t.mode)}</p></div>${badge(t.state)}</div>
      <div class="due-colonne">
        <div class="carta"><h2>Dettagli</h2>
          <p>Locali: <b>${t.localeIds.map((l) => nomiLocali.get(l) || `Locale ${l}`).join(', ')}</b></p>
          <p>Iscrizioni: <b>${dataOra(t.registrationStart)} → ${dataOra(t.registrationEnd)}</b></p>
          <p>Svolgimento: <b>${dataOra(t.startDate)} → ${dataOra(t.endDate)}</b></p>
          <p>Posti: <b>${t.maxPartecipanti || 'nessun limite'}</b> · Regolamento versione <b>${t.regolamentoVersione ?? '–'}</b></p>
          <p>Punti: <code>${t.scoringCriteria}</code></p>
          ${t.tiebreakCriteria ? html`<p>Spareggi: <code>${t.tiebreakCriteria}</code></p>` : ''}
        </div>
        <div class="carta"><h2>${giocatore ? 'Partecipazione' : 'Gestione'}</h2>
          ${giocatore ? html`
            ${iscrizione ? html`<p>Sei iscritto (iscrizione ${iscrizione}).</p>
              <button class="pericolo" type="button" data-azione="ritira">Ritira l'iscrizione</button>`
            : t.state === 'APERTO' ? html`<p class="tenue">Le iscrizioni sono aperte.</p>
              <button class="primario" type="button" data-azione="iscriviti">${t.mode === 'SQUADRE' ? 'Iscrivi la tua squadra' : 'Iscriviti'}</button>`
            : html`<p class="tenue">Le iscrizioni non sono aperte.</p>`}` : ''}
          ${s.role === 'PIATTAFORMA' ? html`<div class="riga">
            ${['CREATO', 'APERTO', 'IN_CORSO'].includes(t.state) ? html`<button type="button" data-azione="calendario">Genera il calendario</button>` : ''}
            ${t.state === 'IN_CORSO' ? html`<button type="button" data-azione="classifica">Aggiorna la classifica</button>
              <button class="pericolo" type="button" data-azione="chiudi">Chiudi il torneo</button>` : ''}</div>
            <p class="aiuto">Il calendario si genera a iscrizioni chiuse; si può rigenerare finché non è giocato nessun incontro.</p>` : ''}
          ${s.role && s.role !== 'PIATTAFORMA' ? html`<p class="tenue">Il torneo è gestito dall'amministratore di piattaforma.</p>` : ''}
        </div>
      </div>
      <div class="carta"><div class="carta-testa"><h2>Classifica</h2>
        <span class="tenue">${classifica && classifica.lastUpdatedAt ? `aggiornata ${dataOra(classifica.lastUpdatedAt)}` : ''}</span></div>
        ${voci.length ? html`<table><tr><th>Posizione</th><th>Partecipante</th><th>Punti</th></tr>
          ${voci.map((v) => html`<tr><td>${v.position}</td><td>${v.participantName || v.participantId}</td><td>${numero(v.points, 1)}</td></tr>`)}</table>`
        : vuoto('La classifica si forma con le partite del torneo.')}
      </div>
      ${calendario ? html`<div class="carta"><h2>Calendario</h2>
        <p class="aiuto">Il codice dell'incontro serve per avviare la partita di torneo dalla pagina Giochi.</p>
        <table><tr><th>Codice incontro</th><th>Data</th><th>Contendenti</th><th>Locale</th><th>Stato</th></tr>
          ${calendario.map((c) => html`<tr><td><b>${c.idIncontro}</b></td><td>${dataOra(c.dataOra)}</td>
            <td>${c.contenderIds.map((p, i) => html`${i ? ' – ' : ''}<span ${t.mode === 'SQUADRE' ? html`data-squadra="${p}"` : html`data-utente="${p}"`}>${p}</span>`)}</td>
            <td>${nomiLocali.get(c.localeId) || c.localeId}</td><td>${badge(c.stato)}</td></tr>`)}</table></div>` : ''}`);
    riempiNomi(vista);
    return t;
  }

  let t = await disegna();
  alClic(vista, {
    iscriviti: async () => {
      if (t.mode === 'SQUADRE') {
        finestra('Iscrivi la squadra', html`
          <form class="modulo"><label>Codice della squadra <input name="squadra" type="number" min="1" required>
            <span class="aiuto">Solo il capitano può iscriverla.</span></label>
            <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
              <button class="primario" type="submit">Iscrivi</button></div></form>`, (corpo, chiudi) => {
          alInvio(corpo.querySelector('form'), async (dati) => {
            await iscrivi(dati.squadra, 'SQUADRA');
            chiudi();
          });
        });
      } else {
        await iscrivi(s.id, 'INDIVIDUALE');
      }
    },
    ritira: async () => {
      if (!confirm("Ritirare l'iscrizione?")) return;
      const iscrizioni = memoria.leggi(chiaveIscrizioni, {});
      await del(`/tournaments/${id}/registrations/${iscrizioni[id]}`);
      delete iscrizioni[id];
      memoria.scrivi(chiaveIscrizioni, iscrizioni);
      avviso('Iscrizione ritirata.');
      t = await disegna();
    },
    calendario: async () => {
      const incontri = await post(`/tournaments/${id}/schedule`);
      memoria.scrivi(chiaveCalendario, incontri);
      avviso(`Calendario generato: ${incontri.length} incontri.`);
      t = await disegna();
    },
    classifica: async () => { await put(`/tournaments/${id}/ranking`); avviso('Classifica aggiornata.'); t = await disegna(); },
    chiudi: async () => {
      if (!confirm('Chiudere il torneo? La classifica finale viene congelata.')) return;
      await post(`/tournaments/${id}/close`);
      avviso('Torneo chiuso.');
      t = await disegna();
    },
  });

  async function iscrivi(participantId, tipo) {
    const r = await post(`/tournaments/${id}/registrations`, { participantId: Number(participantId), tipo });
    const iscrizioni = memoria.leggi(chiaveIscrizioni, {});
    iscrizioni[id] = r.registrationId;
    memoria.scrivi(chiaveIscrizioni, iscrizioni);
    const esito = { ATTIVA: 'Iscrizione confermata.', LISTA_ATTESA: "Posti esauriti: sei in lista d'attesa.",
      IN_ATTESA_COMPLETAMENTO: 'La squadra ha meno di due membri: iscrizione in attesa di completamento.' }[r.stato];
    avviso(esito || 'Iscrizione registrata.');
    t = await disegna();
  }
}
