// Accesso con e-mail e password, e registrazione di un nuovo giocatore (UC-01, UC-02).
import { apriSessione, post } from '../api.js';
import { alInvio, avviso, html, mostra } from '../ui.js';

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
}
