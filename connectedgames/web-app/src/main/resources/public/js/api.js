// Chiamate alle API REST attraverso la web-app (stesso indirizzo, percorsi /api/...) e sessione.

const CHIAVE_SESSIONE = 'cg.sessione';

export const RUOLI = {
  PIATTAFORMA: 'Amministratore di piattaforma',
  GIOCO: 'Amministratore di gioco',
  LOCALE: 'Amministratore di locale',
};

export class ApiError extends Error {
  constructor(status, message) {
    super(message);
    this.status = status;
  }
}

function contenutoToken(token) {
  const parte = (token.split('.')[1] || '').replace(/-/g, '+').replace(/_/g, '/');
  const base64 = parte.padEnd(Math.ceil(parte.length / 4) * 4, '=');
  const byte = Uint8Array.from(atob(base64), (c) => c.charCodeAt(0));
  return JSON.parse(new TextDecoder().decode(byte));
}

/** Sessione corrente { token, id, username, role, exp }, oppure null se assente o scaduta. */
export function sessione() {
  const salvata = sessionStorage.getItem(CHIAVE_SESSIONE);
  if (!salvata) return null;
  const s = JSON.parse(salvata);
  if (s.exp && s.exp * 1000 < Date.now()) {
    sessionStorage.removeItem(CHIAVE_SESSIONE);
    return null;
  }
  return s;
}

export function apriSessione(token) {
  const dati = contenutoToken(token);
  const s = { token, id: Number(dati.sub), username: dati.username, role: dati.role || null, exp: dati.exp };
  sessionStorage.setItem(CHIAVE_SESSIONE, JSON.stringify(s));
  return s;
}

export function chiudiSessione() {
  sessionStorage.removeItem(CHIAVE_SESSIONE);
}

async function richiesta(metodo, percorso, corpo, token) {
  const headers = { Accept: 'application/json' };
  if (corpo !== undefined) headers['Content-Type'] = 'application/json';
  if (token) headers.Authorization = 'Bearer ' + token;
  let risposta;
  try {
    risposta = await fetch('/api' + percorso, {
      method: metodo,
      headers,
      body: corpo === undefined ? undefined : JSON.stringify(corpo),
    });
  } catch {
    throw new ApiError(0, 'Interfaccia web non raggiungibile: è avviata?');
  }
  const testo = await risposta.text();
  let dati = null;
  if (testo) {
    try { dati = JSON.parse(testo); } catch { dati = null; }
  }
  if (!risposta.ok) {
    throw new ApiError(risposta.status, (dati && dati.message) || `Errore ${risposta.status}.`);
  }
  return dati;
}

/** Chiamata con il token dell'utente collegato; un 401 chiude la sessione e riporta all'accesso. */
export async function api(metodo, percorso, corpo) {
  const s = sessione();
  try {
    return await richiesta(metodo, percorso, corpo, s && s.token);
  } catch (e) {
    if (e.status === 401 && s) {
      // Token rinnovato mentre la richiesta era in corso: si ripete con quello nuovo.
      const ora = sessione();
      if (ora && ora.token !== s.token) return api(metodo, percorso, corpo);
      chiudiSessione();
      window.dispatchEvent(new Event('cg:uscita'));
    }
    throw e;
  }
}

let rinnovoInCorso = null;

/**
 * Se il ruolo dell'utente è cambiato rispetto a quello scritto nel token (UC-05), chiede un token
 * nuovo e lo salva. Restituisce la nuova sessione, oppure null se non è cambiato nulla. Le chiamate
 * contemporanee condividono lo stesso controllo, così il token si rinnova una volta sola.
 */
export function aggiornaRuolo() {
  if (!rinnovoInCorso) {
    rinnovoInCorso = (async () => {
      const s = sessione();
      if (!s) return null;
      const io = await get('/auth/validate');
      if ((io.role || null) === s.role) return null;
      return apriSessione((await post('/auth/refresh')).token);
    })().finally(() => { rinnovoInCorso = null; });
  }
  return rinnovoInCorso;
}

/** Chiamata con un token diverso da quello dell'utente: la credenziale di un edge, nel simulatore. */
export function apiConToken(token, metodo, percorso, corpo) {
  return richiesta(metodo, percorso, corpo, token);
}

export const get = (percorso) => api('GET', percorso);
export const post = (percorso, corpo) => api('POST', percorso, corpo);
export const put = (percorso, corpo) => api('PUT', percorso, corpo);
export const patch = (percorso, corpo) => api('PATCH', percorso, corpo);
export const del = (percorso) => api('DELETE', percorso);

/** Query string con i soli parametri valorizzati: qs({ a: 1, b: '' }) → "?a=1". */
export function qs(parametri) {
  const p = new URLSearchParams();
  for (const [chiave, valore] of Object.entries(parametri)) {
    if (valore !== undefined && valore !== null && valore !== '') p.append(chiave, valore);
  }
  const testo = p.toString();
  return testo ? '?' + testo : '';
}

// --- Nomi di giocatori e squadre, letti una volta e tenuti in memoria ------------------------

const nomiUtenti = new Map();
const nomiSquadre = new Map();

export function nomeUtente(id) {
  if (id === null || id === undefined) return Promise.resolve('Ospite');
  if (!nomiUtenti.has(id)) {
    nomiUtenti.set(id, get(`/users/${id}`).then((u) => u.username).catch(() => `Giocatore ${id}`));
  }
  return nomiUtenti.get(id);
}

export function nomeSquadra(id) {
  if (id === null || id === undefined) return Promise.resolve('Ospite');
  if (!nomiSquadre.has(id)) {
    nomiSquadre.set(id, get(`/teams/${id}`).then((t) => t.nome).catch(() => `Squadra ${id}`));
  }
  return nomiSquadre.get(id);
}

/** Sostituisce il testo degli elementi con data-utente o data-squadra con il nome corrispondente. */
export function riempiNomi(radice) {
  radice.querySelectorAll('[data-utente]').forEach((el) => {
    nomeUtente(Number(el.dataset.utente)).then((nome) => { el.textContent = nome; });
  });
  radice.querySelectorAll('[data-squadra]').forEach((el) => {
    nomeSquadra(Number(el.dataset.squadra)).then((nome) => { el.textContent = nome; });
  });
}

// --- Dati ricordati da questo browser (non esistono API per elencarli) -----------------------

export const memoria = {
  leggi(chiave, predefinito) {
    try {
      const valore = localStorage.getItem(chiave);
      return valore ? JSON.parse(valore) : predefinito;
    } catch {
      return predefinito;
    }
  },
  scrivi(chiave, valore) {
    localStorage.setItem(chiave, JSON.stringify(valore));
  },
};

/** Credenziali degli edge registrati da questo browser: { [edgeId]: { credenziale, scadenza, localeId } }. */
export const credenzialiEdge = {
  tutte: () => memoria.leggi('cg.edge', {}),
  di: (edgeId) => memoria.leggi('cg.edge', {})[edgeId],
  salva(edgeId, dati) {
    const tutte = memoria.leggi('cg.edge', {});
    tutte[edgeId] = { ...(tutte[edgeId] || {}), ...dati };
    memoria.scrivi('cg.edge', tutte);
  },
};
