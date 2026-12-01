// Componenti dell'interfaccia: HTML con escape automatico, formattazione, finestre, avvisi.

/** HTML già sicuro, da non ri-codificare. */
export class Raw {
  constructor(testo) { this.testo = testo; }
  toString() { return this.testo; }
}

export const raw = (testo) => new Raw(String(testo));

const ESCAPE = { '&': '&amp;', '<': '&lt;', '>': '&gt;', '"': '&quot;', "'": '&#39;' };
export const esc = (testo) => String(testo).replace(/[&<>"']/g, (c) => ESCAPE[c]);

function rendi(valore) {
  if (valore === null || valore === undefined || valore === false) return '';
  if (valore instanceof Raw) return valore.testo;
  if (Array.isArray(valore)) return valore.map(rendi).join('');
  return esc(valore);
}

/** Template HTML: i valori inseriti vengono codificati, salvo quelli già prodotti da html`` o raw(). */
export function html(parti, ...valori) {
  let risultato = parti[0];
  valori.forEach((valore, i) => { risultato += rendi(valore) + parti[i + 1]; });
  return new Raw(risultato);
}

export function mostra(elemento, contenuto) {
  elemento.innerHTML = rendi(contenuto);
  return elemento;
}

/** Attributo booleano condizionato: html`<button ${se(x, 'disabled')}>`. */
export const se = (condizione, attributo) => (condizione ? raw(attributo) : '');
export const scelto = (a, b) => se(String(a) === String(b), 'selected');

export function opzioni(elenco, valoreDi, testoDi, selezionato) {
  return elenco.map((x) => html`<option value="${valoreDi(x)}" ${scelto(valoreDi(x), selezionato)}>${testoDi(x)}</option>`);
}

export const caricamento = () => html`<div class="caricamento"><span class="rotella"></span> Caricamento…</div>`;
export const vuoto = (testo) => html`<div class="vuoto">${testo}</div>`;

// --- Formattazione ------------------------------------------------------------------------

export function dataOra(iso) {
  if (!iso) return '–';
  return new Date(iso).toLocaleString('it-IT', { dateStyle: 'short', timeStyle: 'short' });
}

export function ora(iso) {
  if (!iso) return '–';
  return new Date(iso).toLocaleTimeString('it-IT');
}

export function durata(secondi) {
  if (secondi === null || secondi === undefined) return '–';
  const minuti = Math.floor(secondi / 60);
  return `${minuti}:${String(secondi % 60).padStart(2, '0')}`;
}

export function numero(valore, decimali = 0) {
  if (valore === null || valore === undefined) return '–';
  return Number(valore).toLocaleString('it-IT', { maximumFractionDigits: decimali });
}

/** Da valore ISO a valore di un campo datetime-local, e viceversa. */
export function perCampoData(iso) {
  if (!iso) return '';
  const d = new Date(iso);
  d.setMinutes(d.getMinutes() - d.getTimezoneOffset());
  return d.toISOString().slice(0, 16);
}
export const daCampoData = (valore) => (valore ? new Date(valore).toISOString() : null);

const TIPO_BADGE = {
  DISPONIBILE: 'ok', ATTIVO: 'ok', ATTIVA: 'ok', ONLINE: 'ok', VITTORIA: 'ok', COMPLETI: 'ok',
  IN_CORSO: 'info', APERTO: 'info',
  OCCUPATO: 'warn', SOSPESA: 'warn', IN_ATTESA: 'warn', LISTA_ATTESA: 'warn', IN_ATTESA_COMPLETAMENTO: 'warn',
  MANUTENZIONE: 'warn', DEGRADATO: 'warn', FORFAIT: 'warn', PARZIALI: 'warn',
  FUORI_SERVIZIO: 'err', GUASTO: 'err', OFFLINE: 'err', ANNULLATA: 'err', ANNULLATO: 'err', SOSPESO: 'err',
  DISABILITATO: 'err', DISMESSO: 'err', REVOCATO: 'err', RITIRATA: 'err', SCONFITTA: 'err',
};
const ETICHETTE = {
  FUORI_SERVIZIO: 'Fuori servizio', IN_CORSO: 'In corso', IN_ATTESA: 'In attesa', LISTA_ATTESA: "Lista d'attesa",
  IN_ATTESA_COMPLETAMENTO: 'Da completare', PIATTAFORMA: 'Piattaforma',
};
export const etichetta = (valore) =>
  ETICHETTE[valore] || (valore ? valore.charAt(0) + valore.slice(1).toLowerCase().replace(/_/g, ' ') : '');

export function badge(stato) {
  if (!stato) return '';
  return html`<span class="badge badge-${TIPO_BADGE[stato] || 'neutro'}">${etichetta(stato)}</span>`;
}

// --- Avvisi e finestre --------------------------------------------------------------------

export function avviso(messaggio, tipo = 'ok') {
  const contenitore = document.getElementById('avvisi');
  const el = document.createElement('div');
  el.className = `avviso ${tipo}`;
  el.textContent = messaggio;
  contenitore.append(el);
  setTimeout(() => el.remove(), tipo === 'err' ? 7000 : 4000);
}

export const errore = (e) => avviso((e && e.message) || String(e), 'err');

/** Apre una finestra modale; dopoApertura(corpo, chiudi) aggancia gli eventi. Restituisce chiudi(). */
export function finestra(titolo, contenuto, dopoApertura) {
  const d = document.createElement('dialog');
  d.className = 'finestra';
  mostra(d, html`
    <div class="finestra-testa"><h2>${titolo}</h2><button class="icona" type="button" data-chiudi aria-label="Chiudi">✕</button></div>
    <div class="finestra-corpo">${contenuto}</div>`);
  document.body.append(d);
  const chiudi = () => d.close();
  d.addEventListener('close', () => d.remove());
  d.querySelector('[data-chiudi]').addEventListener('click', chiudi);
  d.querySelectorAll('[data-annulla]').forEach((b) => b.addEventListener('click', chiudi));
  d.showModal();
  if (dopoApertura) dopoApertura(d.querySelector('.finestra-corpo'), chiudi);
  const primoCampo = d.querySelector('.finestra-corpo input:not([disabled]), .finestra-corpo select, .finestra-corpo textarea');
  if (primoCampo) primoCampo.focus();
  return chiudi;
}

// --- Moduli e azioni ----------------------------------------------------------------------

/** Valori dei campi con name: numeri per i campi number (vuoto → null), booleani per le spunte. */
export function datiModulo(modulo) {
  const dati = {};
  for (const el of modulo.elements) {
    if (!el.name || el.disabled) continue;
    if (el.type === 'checkbox') {
      dati[el.name] = el.checked;
    } else if (el.type === 'radio') {
      if (el.checked) dati[el.name] = el.value;
    } else {
      const valore = el.value.trim();
      dati[el.name] = el.type === 'number' ? (valore === '' ? null : Number(valore)) : valore;
    }
  }
  return dati;
}

/** Gestisce l'invio di un modulo: blocca il pulsante durante la richiesta e mostra gli errori. */
export function alInvio(modulo, azione) {
  modulo.addEventListener('submit', async (evento) => {
    evento.preventDefault();
    const pulsante = modulo.querySelector('[type="submit"]');
    if (pulsante) pulsante.disabled = true;
    try {
      await azione(datiModulo(modulo), modulo);
    } catch (e) {
      errore(e);
    } finally {
      if (pulsante) pulsante.disabled = false;
    }
  });
}

/** Clic sui pulsanti con data-azione="nome": chiama azioni[nome](dataset, pulsante). */
export function alClic(radice, azioni) {
  radice.addEventListener('click', async (evento) => {
    const pulsante = evento.target.closest('[data-azione]');
    if (!pulsante || !radice.contains(pulsante)) return;
    const azione = azioni[pulsante.dataset.azione];
    if (!azione) return;
    evento.preventDefault();
    pulsante.disabled = true;
    try {
      await azione(pulsante.dataset, pulsante);
    } catch (e) {
      errore(e);
    } finally {
      pulsante.disabled = false;
    }
  });
}

/** Periodo nel formato delle statistiche: '' (tutto), 'AAAA' oppure 'AAAA-MM'. */
export function campoPeriodo(nome = 'periodo') {
  return html`
    <label>Periodo
      <select name="${nome}-tipo" data-periodo="${nome}">
        <option value="">Tutto lo storico</option>
        <option value="anno">Un anno</option>
        <option value="mese">Un mese</option>
      </select>
    </label>
    <label class="nascosto" data-periodo-anno="${nome}">Anno <input name="${nome}-anno" type="number" min="2000" max="2100" value="${new Date().getFullYear()}"></label>
    <label class="nascosto" data-periodo-mese="${nome}">Mese <input name="${nome}-mese" type="month" value="${new Date().toISOString().slice(0, 7)}"></label>`;
}

export function attivaPeriodo(radice, nome = 'periodo') {
  const scelta = radice.querySelector(`[data-periodo="${nome}"]`);
  const aggiorna = () => {
    radice.querySelector(`[data-periodo-anno="${nome}"]`).classList.toggle('nascosto', scelta.value !== 'anno');
    radice.querySelector(`[data-periodo-mese="${nome}"]`).classList.toggle('nascosto', scelta.value !== 'mese');
  };
  scelta.addEventListener('change', aggiorna);
  aggiorna();
}

export function leggiPeriodo(dati, nome = 'periodo') {
  if (dati[`${nome}-tipo`] === 'anno') return String(dati[`${nome}-anno`] || '');
  if (dati[`${nome}-tipo`] === 'mese') return dati[`${nome}-mese`] || '';
  return '';
}
