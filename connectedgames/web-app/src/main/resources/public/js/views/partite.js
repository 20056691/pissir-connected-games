// Partite: avvio, elenco, dettaglio con tabellone ed eventi, gestione e simulatore dell'edge
// (UC-19 → UC-25, UC-32).
import { apiConToken, credenzialiEdge, get, post, put, qs, riempiNomi } from '../api.js';
import {
  alClic, alInvio, avviso, badge, caricamento, dataOra, durata, finestra, html, mostra, opzioni, ora, vuoto,
} from '../ui.js';

const STATI = ['IN_CORSO', 'SOSPESA', 'TERMINATA', 'ANNULLATA'];
const EVENTI_DI_SISTEMA = {
  SOSPENSIONE: 'Sospensione', RIPRESA: 'Ripresa', CORREZIONE: 'Correzione del punteggio',
  TERMINE: 'Fine partita', ANNULLAMENTO: 'Annullamento',
};
const ATTIVA = (stato) => stato === 'IN_CORSO' || stato === 'SOSPESA';

/** Nome di un contendente, risolto più tardi da riempiNomi. */
function contendente(p, modalita) {
  if (p.participantId === null || p.participantId === undefined) return html`<span>Ospite</span>`;
  return modalita === 'SQUADRE'
    ? html`<span data-squadra="${p.participantId}">Squadra ${p.participantId}</span>`
    : html`<span data-utente="${p.participantId}">Giocatore ${p.participantId}</span>`;
}

// --- Avvio di una partita ------------------------------------------------------------------

export function nuovaPartita(s, gioco, tipologia) {
  const posti = tipologia ? tipologia.numeroContendenti : 2;
  const indici = [...Array(posti).keys()];
  finestra('Nuova partita', html`
    <form class="modulo">
      <p class="tenue">${gioco.label} · ${gioco.nome}. Indica chi gioca in ogni postazione: il codice giocatore
        si trova nel profilo di ciascuno.</p>
      <label>Modalità <select name="modalita">
        <option value="INDIVIDUALE">Giocatori singoli</option><option value="SQUADRE">Squadre</option></select></label>
      ${indici.map((i) => html`
        <div class="riga">
          <label class="spazio">Postazione ${i + 1}
            <input name="p${i}" type="number" min="1" data-postazione="${i}" placeholder="Codice giocatore" value="${i === 0 ? s.id : ''}"></label>
          <label class="spunta" data-ospite><input type="checkbox" name="ospite${i}" data-ospite-di="${i}"> Ospite</label>
        </div>
        <span class="verifica" data-verifica="${i}"></span>`)}
      <label>Incontro di torneo <input name="incontroId" type="number" min="1" placeholder="Facoltativo">
        <span class="aiuto">Solo se la partita è un incontro di un torneo: il codice è nel calendario del torneo.</span></label>
      <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
        <button class="primario" type="submit">Avvia la partita</button></div>
    </form>`, (corpo, chiudi) => {
    const modulo = corpo.querySelector('form');
    const squadre = () => modulo.modalita.value === 'SQUADRE';
    const verifica = async (i) => {
      const campo = modulo[`p${i}`];
      const esito = corpo.querySelector(`[data-verifica="${i}"]`);
      if (!campo.value || campo.disabled) { esito.textContent = ''; return; }
      try {
        if (squadre()) {
          const squadra = await get(`/teams/${campo.value}`);
          esito.textContent = `✓ ${squadra.nome} (${squadra.playerIds.length} membri)`;
        } else {
          const utente = await get(`/users/${campo.value}`);
          esito.textContent = `✓ ${utente.username}`;
        }
        esito.className = 'verifica ok';
      } catch {
        esito.textContent = squadre() ? 'Squadra non trovata' : 'Giocatore non trovato';
        esito.className = 'verifica err';
      }
    };
    modulo.addEventListener('change', (evento) => {
      if (evento.target.name === 'modalita') {
        corpo.querySelectorAll('[data-ospite]').forEach((el) => el.classList.toggle('nascosto', squadre()));
        indici.forEach((i) => {
          const campo = modulo[`p${i}`];
          campo.placeholder = squadre() ? 'Codice squadra' : 'Codice giocatore';
          if (squadre()) { modulo[`ospite${i}`].checked = false; campo.disabled = false; }
          verifica(i);
        });
      } else if (evento.target.dataset.ospiteDi !== undefined) {
        const i = evento.target.dataset.ospiteDi;
        modulo[`p${i}`].disabled = evento.target.checked;
        verifica(i);
      } else if (evento.target.dataset.postazione !== undefined) {
        verifica(evento.target.dataset.postazione);
      }
    });
    indici.forEach(verifica);
    alInvio(modulo, async (dati) => {
      const participantIds = indici.map((i) => (dati[`ospite${i}`] && !squadre() ? null : dati[`p${i}`]));
      if (participantIds.some((p, i) => p === null && !dati[`ospite${i}`])) {
        throw new Error('Indica un codice per ogni postazione, oppure segna gli ospiti.');
      }
      const m = await post('/matches', {
        gameId: gioco.gameId, modalita: dati.modalita, participantIds, incontroId: dati.incontroId || null,
      });
      chiudi();
      avviso(`Partita ${m.idPartita} avviata.`);
      location.hash = `#/partite/${m.idPartita}`;
    });
  });
}

// --- Elenco --------------------------------------------------------------------------------

export async function partite(vista, s) {
  mostra(vista, caricamento());
  const giocatore = !s.role;
  const [elencoGiochi, elencoLocali] = await Promise.all([get('/games'), get('/locales')]);
  let giochiScelti = elencoGiochi;
  if (s.role === 'LOCALE') {
    const miei = new Set(elencoLocali.filter((l) => l.adminId === s.id).map((l) => l.localeId));
    giochiScelti = elencoGiochi.filter((g) => miei.has(g.localeId));
  }
  const giochiPerId = new Map(elencoGiochi.map((g) => [g.gameId, g]));
  const filtro = { mie: giocatore, gameId: '', stato: '' };

  mostra(vista, html`
    <div class="testata"><div><h1>${giocatore ? 'Le mie partite' : 'Partite'}</h1>
      <p class="sottotitolo">${giocatore ? 'Lo storico delle partite che hai giocato, dalla più recente.'
        : 'Le partite dei giochi, dalla più recente. Apri una partita per gestirla.'}</p></div></div>
    <div class="barra-filtri">
      ${giocatore ? html`<label class="spunta"><input type="checkbox" data-filtro="mie" checked> Solo le mie</label>` : ''}
      <label>Gioco <select data-filtro="gameId"><option value="">Tutti i giochi</option>
        ${opzioni(giochiScelti, (g) => g.gameId, (g) => g.label, '')}</select></label>
      <label>Stato <select data-filtro="stato"><option value="">Tutti gli stati</option>
        ${STATI.map((st) => html`<option value="${st}">${badgeTesto(st)}</option>`)}</select></label>
    </div>
    <div data-elenco>${caricamento()}</div>`);
  const contenitore = vista.querySelector('[data-elenco]');

  async function carica() {
    mostra(contenitore, caricamento());
    let elenco = await get('/matches' + qs({ playerId: filtro.mie ? s.id : '', gameId: filtro.gameId, stato: filtro.stato }));
    if (s.role === 'LOCALE' && !filtro.gameId) {
      const miei = new Set(giochiScelti.map((g) => g.gameId));
      elenco = elenco.filter((m) => miei.has(m.gameId));
    }
    if (!elenco.length) {
      mostra(contenitore, vuoto(giocatore ? 'Nessuna partita: avviane una dalla pagina Giochi.' : 'Nessuna partita con questi criteri.'));
      return;
    }
    mostra(contenitore, html`
      <div class="tabella-contenitore"><table>
        <tr><th>Inizio</th><th>Gioco</th><th>Contendenti</th><th>Risultato</th><th>Stato</th>${giocatore ? html`<th>Esito</th>` : ''}</tr>
        ${elenco.map((m) => {
          const mio = (m.partecipanti || []).find((p) => (p.playerIds || []).includes(s.id));
          const g = giochiPerId.get(m.gameId);
          return html`<tr class="cliccabile" data-azione="apri" data-id="${m.idPartita}">
            <td>${dataOra(m.dataOra)}</td><td>${g ? g.label : `Gioco ${m.gameId}`}</td>
            <td>${(m.partecipanti || []).map((p, i) => html`${i ? ' – ' : ''}${contendente(p, m.modalita)}`)}</td>
            <td>${m.risultato || '–'}</td><td>${badge(m.stato)}</td>
            ${giocatore ? html`<td>${mio ? badge(mio.esito) : ''}</td>` : ''}</tr>`;
        })}
      </table></div>`);
    riempiNomi(contenitore);
  }

  vista.addEventListener('change', (evento) => {
    const nome = evento.target.dataset.filtro;
    if (!nome) return;
    filtro[nome] = evento.target.type === 'checkbox' ? evento.target.checked : evento.target.value;
    carica().catch((e) => mostra(contenitore, vuoto(e.message)));
  });
  alClic(vista, { apri: ({ id }) => { location.hash = `#/partite/${id}`; } });
  await carica();
}

function badgeTesto(stato) {
  return { IN_CORSO: 'In corso', SOSPESA: 'Sospesa', TERMINATA: 'Terminata', ANNULLATA: 'Annullata' }[stato];
}

// --- Dettaglio -----------------------------------------------------------------------------

export async function partita(vista, s, id) {
  mostra(vista, caricamento());
  let m = await get(`/matches/${id}`);
  const gioco = await get(`/games/${m.gameId}`).catch(() => null);
  const [tipologia, locale] = gioco
    ? await Promise.all([get(`/game-types/${gioco.gameTypeId}`).catch(() => null), get(`/locales/${gioco.localeId}`).catch(() => null)])
    : [null, null];
  const gestore = s.role === 'PIATTAFORMA' || (s.role === 'LOCALE' && locale && locale.adminId === s.id);
  let eventi = [];
  let ultimoStato = null;
  let timer = null;
  let chiusa = false;

  mostra(vista, html`
    <div class="testata"><div><a href="#/partite">← Partite</a><h1>Partita ${id}</h1>
      <p class="sottotitolo">${gioco ? gioco.label : `Gioco ${m.gameId}`}${locale ? ` · ${locale.nome}` : ''}</p></div>
      <div data-stato></div></div>
    <div class="carta"><div class="tabellone" data-tabellone></div><div class="dati-partita" data-dati></div></div>
    ${gestore ? html`<div class="carta"><h2>Gestione della partita</h2><div class="riga" data-azioni></div></div>` : ''}
    <div class="carta" data-simulatore></div>
    <div class="carta"><h2>Eventi</h2><div data-eventi></div></div>`);

  const parte = (nome) => vista.querySelector(`[data-${nome}]`);

  function disegnaTabellone() {
    mostra(parte('stato'), badge(m.stato));
    mostra(parte('tabellone'), (m.partecipanti || []).map((p, i) => html`
      <div class="postazione ${p.esito === 'VITTORIA' ? 'vincitore' : ''}">
        <div class="numero">Postazione ${i + 1}</div>
        <div class="chi">${contendente(p, m.modalita)}</div>
        <div class="punti">${p.punteggio ?? 0}</div>
        ${p.esito ? badge(p.esito) : ''}
      </div>`));
    const trascorsa = m.durata ?? Math.max(0, Math.floor((Date.now() - Date.parse(m.dataOra)) / 1000));
    mostra(parte('dati'), html`
      <span>Inizio <b>${dataOra(m.dataOra)}</b></span>
      <span>Durata <b>${durata(trascorsa)}</b></span>
      <span>Risultato <b>${m.risultato || '–'}</b></span>
      <span>Modalità <b>${m.modalita === 'SQUADRE' ? 'Squadre' : 'Giocatori singoli'}</b></span>
      ${m.incontroId ? html`<span>Incontro di torneo <b>${m.incontroId}</b></span>` : ''}`);
    riempiNomi(parte('tabellone'));
  }

  function dettaglioEvento(e) {
    if (e.tipo === 'CORREZIONE' && e.valore) {
      try {
        const v = JSON.parse(e.valore);
        return `Nuovo risultato ${v.risultato}: ${v.motivo}`;
      } catch { return e.valore; }
    }
    if (EVENTI_DI_SISTEMA[e.tipo]) return e.valore || '';
    return e.valore ? `Postazione ${e.valore}` : '';
  }

  function disegnaEventi() {
    mostra(parte('eventi'), eventi.length ? html`
      <div class="tabella-contenitore"><table>
        <tr><th>Ora</th><th>Evento</th><th>Dettaglio</th><th>N° sequenza</th></tr>
        ${[...eventi].reverse().map((e) => html`<tr>
          <td>${ora(e.timestamp)}</td><td>${EVENTI_DI_SISTEMA[e.tipo] ? html`<b>${EVENTI_DI_SISTEMA[e.tipo]}</b>` : e.tipo}</td>
          <td>${dettaglioEvento(e)}</td><td>${e.sequenceNumber ?? ''}</td></tr>`)}
      </table></div>` : vuoto("Ancora nessun evento: li invia l'edge del gioco durante la partita."));
  }

  function disegnaAzioni() {
    if (!gestore) return;
    const attiva = ATTIVA(m.stato);
    mostra(parte('azioni'), html`
      ${m.stato === 'IN_CORSO' ? html`<button type="button" data-azione="sospendi">Sospendi</button>` : ''}
      ${m.stato === 'SOSPESA' ? html`<button type="button" data-azione="riprendi">Riprendi</button>` : ''}
      ${attiva ? html`<button class="primario" type="button" data-azione="termina">Termina adesso</button>` : ''}
      ${m.stato !== 'ANNULLATA' ? html`<button type="button" data-azione="correggi">Correggi il punteggio</button>` : ''}
      ${m.stato !== 'ANNULLATA' ? html`<button class="pericolo" type="button" data-azione="annulla">Annulla la partita</button>` : ''}
      ${m.stato === 'ANNULLATA' ? html`<span class="tenue">La partita è annullata: resta nello storico ma non conta.</span>` : ''}`);
  }

  function disegnaSimulatore() {
    const contenitore = parte('simulatore');
    const credenziale = gioco && (credenzialiEdge.di(gioco.edgeId) || {}).credenziale;
    // Lo vede chi gestisce la partita, oppure chi ha già in questo browser la credenziale dell'edge.
    if (!gioco || !ATTIVA(m.stato) || !(gestore || credenziale)) { contenitore.classList.add('nascosto'); return; }
    contenitore.classList.remove('nascosto');
    const tipiEvento = [...new Set(((tipologia && tipologia.sensors) || []).map((x) => x.tipo))];
    const posti = (m.partecipanti || []).length;
    mostra(contenitore, html`
      <h2>Simulatore del dispositivo edge</h2>
      <p class="tenue">Per provare senza hardware: invia eventi e fine partita come farebbe l'edge ${gioco.edgeId},
        usando la sua credenziale. Il valore di un evento è la postazione a cui si riferisce.</p>
      ${credenziale ? html`
        <div class="riga">${tipiEvento.map((tipo) => [...Array(posti).keys()].map((i) => html`
          <button type="button" data-azione="evento" data-tipo="${tipo}" data-valore="${i + 1}">${tipo} · postazione ${i + 1}</button>`))}
          <button class="primario" type="button" data-azione="fineEdge">Fine partita</button>
          <button class="collegamento" type="button" data-azione="dimentica">Dimentica la credenziale</button></div>`
      : html`
        <form class="modulo" data-credenziale>
          <label>Credenziale dell'edge ${gioco.edgeId}
            <textarea name="credenziale" required placeholder="La riceve l'amministratore di piattaforma quando registra l'edge"></textarea></label>
          <div class="azioni-modulo"><button class="primario" type="submit">Usa questa credenziale</button></div>
        </form>`}`);
    const modulo = contenitore.querySelector('[data-credenziale]');
    if (modulo) {
      alInvio(modulo, async (dati) => {
        credenzialiEdge.salva(gioco.edgeId, { credenziale: dati.credenziale });
        disegnaSimulatore();
      });
    }
  }

  async function aggiorna() {
    clearTimeout(timer);
    [m, eventi] = await Promise.all([get(`/matches/${id}`), get(`/matches/${id}/events`)]);
    if (chiusa) return;
    disegnaTabellone();
    disegnaEventi();
    if (m.stato !== ultimoStato) {
      ultimoStato = m.stato;
      disegnaAzioni();
      disegnaSimulatore();
    }
    if (ATTIVA(m.stato)) timer = setTimeout(() => aggiorna().catch(() => {}), 3000);
  }

  const edge = (metodo, percorso, corpo) =>
    apiConToken(credenzialiEdge.di(gioco.edgeId).credenziale, metodo, percorso, corpo);

  alClic(vista, {
    sospendi: async () => { await post(`/matches/${id}/suspend`); await aggiorna(); },
    riprendi: async () => { await post(`/matches/${id}/resume`); await aggiorna(); },
    termina: async () => { await post(`/matches/${id}/end`); avviso('Partita terminata.'); await aggiorna(); },
    annulla: async () => {
      if (!confirm('Annullare la partita? Resterà nello storico ma non conterà per classifiche e statistiche.')) return;
      await post(`/matches/${id}/cancel`);
      await aggiorna();
    },
    correggi: () => {
      const attuale = (m.partecipanti || []).map((p) => p.punteggio ?? 0).join('-');
      finestra('Correggi il punteggio', html`
        <form class="modulo">
          <label>Risultato corretto <input name="risultato" required value="${attuale}" pattern="\\d{1,6}(-\\d{1,6})*">
            <span class="aiuto">I punteggi nell'ordine delle postazioni, separati da un trattino (es. 10-8).</span></label>
          <label>Motivo <textarea name="motivo" required maxlength="500"></textarea></label>
          <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
            <button class="primario" type="submit">Salva la correzione</button></div>
        </form>`, (corpo, chiudi) => {
        alInvio(corpo.querySelector('form'), async (dati) => {
          await put(`/matches/${id}/score`, { risultato: dati.risultato, motivo: dati.motivo });
          chiudi();
          avviso('Punteggio corretto.');
          await aggiorna();
        });
      });
    },
    evento: async ({ tipo, valore }) => {
      const sequenza = Math.max(0, ...eventi.map((e) => e.sequenceNumber || 0)) + 1;
      await edge('POST', `/matches/${id}/events`, { timestamp: new Date().toISOString(), sequenceNumber: sequenza, tipo, valore });
      await aggiorna();
    },
    fineEdge: async () => { await edge('POST', `/matches/${id}/end`); avviso("Fine partita inviata dall'edge."); await aggiorna(); },
    dimentica: () => { credenzialiEdge.salva(gioco.edgeId, { credenziale: null }); disegnaSimulatore(); },
  });

  await aggiorna();
  return () => { chiusa = true; clearTimeout(timer); };
}
