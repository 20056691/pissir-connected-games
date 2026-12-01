package it.uniupo.pissir.connectedgames.user.dto.user;

import it.uniupo.pissir.connectedgames.user.model.Admin;
import it.uniupo.pissir.connectedgames.user.model.Role;
import it.uniupo.pissir.connectedgames.user.model.User;
import it.uniupo.pissir.connectedgames.user.model.UserStatus;

/**
 * Aggiunti rispetto a user-service.yaml: {@code statisticheVisibili} (lo legge lo Statistics
 * Service), {@code stato} e {@code role} (assente per i giocatori), consultati in UC-05.
 */
public record UserResponse(Long id, String username, String email, String nome, String bio, String fotoProfilo,
                           Boolean statisticheVisibili, UserStatus stato, Role role) {

    public static UserResponse from(User user) {
        return new UserResponse(user.getId(), user.getUsername(), user.getEmail(),
                user.getNome(), user.getBio(), user.getFotoProfilo(),
                !Boolean.FALSE.equals(user.getStatisticheVisibili()), user.getStato(),
                user instanceof Admin admin ? admin.getRole() : null);
    }
}
