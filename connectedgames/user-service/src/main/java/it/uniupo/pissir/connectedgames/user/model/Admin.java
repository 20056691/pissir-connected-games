package it.uniupo.pissir.connectedgames.user.model;

public class Admin extends User {

    private Role role;

    public Role getRole() {
        return role;
    }

    public void setRole(Role role) {
        this.role = role;
    }
}
