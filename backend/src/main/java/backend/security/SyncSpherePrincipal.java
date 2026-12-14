package backend.security;

import java.security.Principal;

public record SyncSpherePrincipal(String email, String deviceId) implements Principal {
    @Override
    public String getName() {
        return email;
    }
}
