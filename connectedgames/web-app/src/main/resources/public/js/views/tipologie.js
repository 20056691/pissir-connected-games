// Catalogo delle tipologie di gioco: dati, sensori, attuatori e regolamento (UC-08, UC-09, UC-10).
import { get, post, put } from '../api.js';
import { alClic, alInvio, avviso, caricamento, finestra, html, mostra, se, vuoto } from '../ui.js';

const pubblicata = (t) => t.versioneRegolamento != null && (t.sensors || []).some((x) => x.obbligatorio);
const MODELLO_REGOLAMENTO = {
  punteggioIniziale: 0,
  regole: [{ evento: 'GOAL', delta: 1, destinatario: 'AVVERSARIO' }],
  fine: { punteggio: 10 },
  spareggio: 'PRIMO_A_SEGNARE',
};

export async function tipologie(vista, s) {
  mostra(vista, caricamento());
  const elenco = await get('/game-types');
  const amministratore = s.role === 'GIOCO';
  mostra(vista, html`
    <div class="testata"><div><h1>Tipologie di gioco</h1>
      <p class="sottotitolo">Una tipologia è installabile nei locali quando ha un regolamento e almeno un sensore obbligatorio.</p></div>
      ${amministratore ? html`<button class="primario" type="button" data-azione="nuova">Nuova tipologia</button>` : ''}</div>
    ${elenco.length ? html`<div class="tabella-contenitore"><table>
      <tr><th>Nome</th><th>Contendenti</th><th>Sensori</th><th>Attuatori</th><th>Regolamento</th><th>Stato</th></tr>
      ${elenco.map((t) => html`<tr class="cliccabile" data-azione="apri" data-id="${t.gameTypeId}">
        <td><b>${t.nome}</b><div class="tenue">${t.descrizione || ''}</div></td><td>${t.numeroContendenti}</td>
        <td>${(t.sensors || []).length}</td><td>${(t.actuators || []).length}</td>
        <td>${t.versioneRegolamento ? `versione ${t.versioneRegolamento}` : '–'}</td>
        <td>${pubblicata(t) ? html`<span class="badge badge-ok">Pubblicata</span>` : html`<span class="badge badge-warn">Da completare</span>`}</td></tr>`)}
    </table></div>` : vuoto('Nessuna tipologia nel catalogo.')}`);

  alClic(vista, {
    apri: ({ id }) => { location.hash = `#/tipologie/${id}`; },
    nuova: () => finestra('Nuova tipologia', html`
      <form class="modulo">
        <label>Nome <input name="nome" required maxlength="100" placeholder="Biliardino"></label>
        <label>Descrizione <textarea name="descrizione" maxlength="1000"></textarea></label>
        <label>Numero di contendenti <input name="numeroContendenti" type="number" min="1" required value="2"></label>
        <div class="azioni-modulo"><button type="button" data-annulla>Annulla</button>
          <button class="primario" type="submit">Crea</button></div>
      </form>`, (corpo, chiudi) => {
      alInvio(corpo.querySelector('form'), async (dati) => {
        const t = await post('/game-types', { nome: dati.nome, descrizione: dati.descrizione || null, numeroContendenti: dati.numeroContendenti });
        chiudi();
        avviso('Tipologia creata: ora aggiungi sensori e regolamento.');
        location.hash = `#/tipologie/${t.gameTypeId}`;
      });
    }),
  });
}

function rigaSensore(x = {}) {
  return html`<tr data-riga data-id="${x.idSensore ?? ''}">
    <td><input data-campo="tipo" required maxlength="50" placeholder="GOAL" value="${x.tipo || ''}"></td>
    <td><input data-campo="descrizione" maxlength="255" value="${x.descrizione || ''}"></td>
    <td><input type="checkbox" data-campo="obbligatorio" ${se(x.obbligatorio, 'checked')} aria-label="Obbligatorio"></td>
    <td><input type="checkbox" data-campo="emulato" ${se(x.emulato, 'checked')} aria-label="Emulabile"></td>
    <td><button class="piccolo pericolo" type="button" data-azione="togli">Togli</button></td></tr>`;
}

function rigaAttuatore(x = {}) {
  return html`<tr data-riga data-id="${x.idAttuatore ?? ''}">
    <td><input data-campo="tipo" required maxlength="50" placeholder="DISPLAY" value="${x.tipo || ''}"></td>
    <td><input data-campo="descrizione" maxlength="255" value="${x.descrizione || ''}"></td>
    <td><input type="checkbox" data-campo="emulato" ${se(x.emulato, 'checked')} aria-label="Emulabile"></td>
    <td><button class="piccolo pericolo" type="button" data-azione="togli">Togli</button></td></tr>`;
}

function leggiRighe(tabella, conObbligatorio, campoId) {
  return [...tabella.querySelectorAll('[data-riga]')].map((riga) => {
    const valore = (campo) => riga.querySelector(`[data-campo="${campo}"]`);
    const voce = {
      tipo: valore('tipo').value.trim(),
      descrizione: valore('descrizione').value.trim() || null,
      emulato: valore('emulato').checked,
    };
    if (conObbligatorio) voce.obbligatorio = valore('obbligatorio').checked;
    if (riga.dataset.id) voce[campoId] = Number(riga.dataset.id);
    return voce;
  }).filter((voce) => voce.tipo);
}

export async function tipologia(vista, s, id) {
  mostra(vista, caricamento());
  const amministratore = s.role === 'GIOCO';

  async function disegna() {
    const t = await get(`/game-types/${id}`);
    const regolamento = t.regolamento ? formatta(t.regolamento) : JSON.stringify(MODELLO_REGOLAMENTO, null, 2);
    const blocco = se(!amministratore, 'disabled');
    mostra(vista, html`
      <div class="testata"><div><a href="#/tipologie">← Tipologie</a><h1>${t.nome}</h1>
        <p class="sottotitolo">${t.versioneRegolamento ? `Regolamento versione ${t.versioneRegolamento}` : 'Regolamento non ancora definito'}</p></div>
        ${pubblicata(t) ? html`<span class="badge badge-ok">Pubblicata</span>` : html`<span class="badge badge-warn">Da completare</span>`}</div>
      <div class="carta"><h2>Dati</h2>
        <form class="modulo in-riga" data-modulo="dati">
          <label>Nome <input name="nome" required maxlength="100" value="${t.nome}" ${blocco}></label>
          <label>Descrizione <input name="descrizione" maxlength="1000" value="${t.descrizione || ''}" ${blocco}></label>
          <label>Contendenti <input name="numeroContendenti" type="number" min="1" required value="${t.numeroContendenti}" ${blocco}></label>
          ${amministratore ? html`<button class="primario" type="submit">Salva i dati</button>` : ''}
        </form></div>
      <div class="carta"><h2>Sensori e attuatori</h2>
        <p class="aiuto">Il tipo del sensore è il tipo di evento che produce (es. GOAL). Obbligatorio: senza quel sensore non si gioca.
          Con giochi installati non si possono togliere sensori esistenti.</p>
        <h3>Sensori</h3>
        <table data-tabella="sensori"><tr><th>Tipo di evento</th><th>Descrizione</th><th>Obbligatorio</th><th>Emulabile</th><th></th></tr>
          ${(t.sensors || []).map((x) => rigaSensore(x))}</table>
        ${amministratore ? html`<button class="piccolo" type="button" data-azione="aggiungiSensore">+ Sensore</button>` : ''}
        <h3>Attuatori e display</h3>
        <table data-tabella="attuatori"><tr><th>Tipo</th><th>Descrizione</th><th>Emulabile</th><th></th></tr>
          ${(t.actuators || []).map((x) => rigaAttuatore(x))}</table>
        ${amministratore ? html`<div class="riga"><button class="piccolo" type="button" data-azione="aggiungiAttuatore">+ Attuatore</button>
          <span class="spazio"></span><button class="primario" type="button" data-azione="salvaComponenti">Salva sensori e attuatori</button></div>` : ''}
      </div>
      <div class="carta"><h2>Regolamento</h2>
        <p class="aiuto">Configurazione JSON: <code>punteggioIniziale</code>, <code>regole</code> (evento, delta, destinatario
          STESSO o AVVERSARIO), <code>fine</code> (condizioni di fine) e, facoltativo, <code>spareggio</code>
          (PRIMO_A_SEGNARE o ULTIMO_A_SEGNARE). Gli eventi devono essere tipi dei sensori. Ogni pubblicazione crea una
          nuova versione; le partite in corso tengono la loro.</p>
        <form class="modulo" data-modulo="regolamento">
          <textarea class="codice" name="regolamento" spellcheck="false" ${blocco}>${regolamento}</textarea>
          ${amministratore ? html`<div class="azioni-modulo"><button class="primario" type="submit">Pubblica una nuova versione</button></div>` : ''}
        </form></div>`);
    if (!amministratore) vista.querySelectorAll('[data-tabella] input').forEach((el) => { el.disabled = true; });
    if (!amministratore) vista.querySelectorAll('[data-azione="togli"]').forEach((el) => el.remove());

    if (amministratore) {
      alInvio(vista.querySelector('[data-modulo="dati"]'), async (dati) => {
        await put(`/game-types/${id}`, { nome: dati.nome, descrizione: dati.descrizione || null, numeroContendenti: dati.numeroContendenti });
        avviso('Dati salvati.');
        await disegna();
      });
      alInvio(vista.querySelector('[data-modulo="regolamento"]'), async (dati) => {
        let testo;
        try {
          testo = JSON.stringify(JSON.parse(dati.regolamento));
        } catch (e) {
          throw new Error(`Il regolamento non è un JSON valido: ${e.message}`);
        }
        const r = await put('/game-types/regulation', { gameTypeId: id, regolamento: testo });
        avviso(`Regolamento pubblicato: versione ${r.versioneRegolamento}.`);
        await disegna();
      });
    }
  }

  alClic(vista, {
    aggiungiSensore: () => vista.querySelector('[data-tabella="sensori"] tbody').insertAdjacentHTML('beforeend', rigaSensore().testo),
    aggiungiAttuatore: () => vista.querySelector('[data-tabella="attuatori"] tbody').insertAdjacentHTML('beforeend', rigaAttuatore().testo),
    togli: (_, pulsante) => pulsante.closest('tr').remove(),
    salvaComponenti: async () => {
      await put('/game-types/components', {
        gameTypeId: id,
        sensors: leggiRighe(vista.querySelector('[data-tabella="sensori"]'), true, 'idSensore'),
        actuators: leggiRighe(vista.querySelector('[data-tabella="attuatori"]'), false, 'idAttuatore'),
      });
      avviso('Sensori e attuatori salvati.');
      await disegna();
    },
  });
  await disegna();
}

function formatta(testo) {
  try { return JSON.stringify(JSON.parse(testo), null, 2); } catch { return testo; }
}
