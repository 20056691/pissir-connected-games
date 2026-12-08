// Accesso con e-mail e password, registrazione di un nuovo giocatore e accesso con provider esterno
// (UC-01, UC-02, UC-03).
import { apriSessione, get, post } from '../api.js';
import { alInvio, avviso, errore, html, mostra } from '../ui.js';

// Il provider scelto si ricorda qui: il ritorno da Google ricarica la pagina con ?code=...&state=...
const CHIAVE_PROVIDER = 'cg.provider';

export function accesso(app, dopoAccesso) {
  mostra(app, html`
    <div class="accesso">
      <div class="accesso-scheda">
        <div class="marchio grande">Connected Games</div>
        <p class="sottotitolo">Giochi da locale connessi: partite, tornei e statistiche</p>
        <div class="schede">
          <button type="button" class="attiva" data-scheda="entra">Accedi</button>
          <button type="button" data-scheda="registra">Registrati</button>
        </div>
        <form class="modulo" data-modulo="entra">
          <label>E-mail <input name="email" type="email" required autocomplete="username"></label>
          <label>Password <input name="password" type="password" required autocomplete="current-password"></label>
          <button class="primario" type="submit">Accedi</button>
        </form>
        <form class="modulo nascosto" data-modulo="registra">
          <label>Nickname
            <input name="username" required minlength="3" maxlength="30" pattern="[A-Za-z0-9_.\\-]{3,30}" autocomplete="nickname">
            <span class="aiuto">Da 3 a 30 caratteri: lettere, cifre, punto, trattino o trattino basso.</span>
          </label>
          <label>Nome e cognome <input name="nome" maxlength="100" autocomplete="name"></label>
          <label>E-mail <input name="email" type="email" required autocomplete="email"></label>
          <label>Password
            <input name="password" type="password" required minlength="8" maxlength="72" autocomplete="new-password">
            <span class="aiuto">Almeno 8 caratteri.</span>
          </label>
          <button class="primario" type="submit">Crea l'account</button>
        </form>
        <div class="provider-esterni nascosto" data-provider-esterni></div>
        <div class="nota nascosto" data-registrato>
          Account creato. Prima di accedere deve essere attivato da un amministratore di piattaforma:
          la verifica dell'e-mail non è ancora disponibile.
        </div>
      </div>
    </div>`);

  const schede = app.querySelectorAll('[data-scheda]');
  schede.forEach((scheda) => scheda.addEventListener('click', () => {
    schede.forEach((s) => s.classList.toggle('attiva', s === scheda));
    app.querySelectorAll('[data-modulo]').forEach((m) => m.classList.toggle('nascosto', m.dataset.modulo !== scheda.dataset.scheda));
    app.querySelector('[data-registrato]').classList.add('nascosto');
  }));

  alInvio(app.querySelector('[data-modulo="entra"]'), async (dati) => {
    const risposta = await post('/auth/login', { email: dati.email, password: dati.password });
    apriSessione(risposta.token);
    dopoAccesso();
  });

  alInvio(app.querySelector('[data-modulo="registra"]'), async (dati, modulo) => {
    await post('/users', { username: dati.username, email: dati.email, password: dati.password, nome: dati.nome || null });
    modulo.reset();
    app.querySelector('[data-registrato]').classList.remove('nascosto');
    avviso('Registrazione completata.');
  });

  mostraProvider(app);
  completaAccessoFederato(app, dopoAccesso);
}

/** Pulsanti "Continua con ..." per i provider configurati (UC-03, passo 1). */
async function mostraProvider(app) {
  let provider;
  try { provider = await get('/auth/providers'); } catch { return; }
  if (!provider.length) return;
  const contenitore = app.querySelector('[data-provider-esterni]');
  if (!contenitore) return;
  mostra(contenitore, html`
    <div class="separatore"><span>oppure</span></div>
    ${provider.map((p) => html`<a class="provider" data-provider="${p.providerId}"
      href="/api/auth/oauth2/${encodeURIComponent(p.providerId)}/authorize">Continua con ${p.nome}</a>`)}`);
  contenitore.classList.remove('nascosto');
  contenitore.querySelectorAll('[data-provider]').forEach((a) => a.addEventListener('click', () => {
    sessionStorage.setItem(CHIAVE_PROVIDER, a.dataset.provider);
  }));
}

/** Ritorno dal provider (UC-03, passo 2): scambia code e state con il servizio utenti. */
async function completaAccessoFederato(app, dopoAccesso) {
  const parametri = new URLSearchParams(location.search);
  const code = parametri.get('code');
  const state = parametri.get('state');
  if (!parametri.has('error') && !(code && state)) return;
  // Code e state valgono una sola volta: via dall'indirizzo, anche se la richiesta fallisce.
  history.replaceState(null, '', location.pathname + location.hash);
  const provider = sessionStorage.getItem(CHIAVE_PROVIDER);
  sessionStorage.removeItem(CHIAVE_PROVIDER);
  if (!code || !state || !provider) {
    avviso('Accesso con il provider annullato o non completato.', 'err');
    return;
  }
  try {
    const risposta = await post(`/auth/oauth2/${encodeURIComponent(provider)}/callback`, { code, state });
    if (risposta.token) {
      apriSessione(risposta.token);
      dopoAccesso();
    } else {
      passoFederato(app, risposta, dopoAccesso);
    }
  } catch (e) {
    errore(e);
  }
}

/** Passo successivo del flusso federato: collegare un account esistente o scegliere il nickname. */
function passoFederato(app, { nextStep, pendingToken, email }, dopoAccesso) {
  const scheda = app.querySelector('.accesso-scheda');
  const collega = nextStep === 'COLLEGAMENTO_ACCOUNT';
  mostra(scheda, collega ? html`
    <div class="marchio grande">Connected Games</div>
    <p class="sottotitolo">Esiste già un account con l'e-mail ${email}. Inserisci la sua password per collegarlo al provider.</p>
    <form class="modulo">
      <label>Password <input name="password" type="password" required autocomplete="current-password"></label>
      <button class="primario" type="submit">Collega e accedi</button>
    </form>` : html`
    <div class="marchio grande">Connected Games</div>
    <p class="sottotitolo">Primo accesso con ${email}: scegli il tuo nickname.</p>
    <form class="modulo">
      <label>Nickname
        <input name="username" required minlength="3" maxlength="30" pattern="[A-Za-z0-9_.\\-]{3,30}" autocomplete="nickname">
        <span class="aiuto">Da 3 a 30 caratteri: lettere, cifre, punto, trattino o trattino basso.</span>
      </label>
      <button class="primario" type="submit">Crea l'account</button>
    </form>`);
  alInvio(scheda.querySelector('form'), async (dati) => {
    const risposta = collega
      ? await post('/auth/oauth2/link', { pendingToken, password: dati.password })
      : await post('/auth/oauth2/register', { pendingToken, username: dati.username });
    apriSessione(risposta.token);
    dopoAccesso();
  });
}
