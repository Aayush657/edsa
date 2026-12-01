package edsa.auth;

import java.util.List;

import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.userdetails.User;
import org.springframework.security.core.userdetails.UserDetails;
import org.springframework.security.core.userdetails.UserDetailsService;
import org.springframework.security.core.userdetails.UsernameNotFoundException;
import org.springframework.stereotype.Service;

/**
 * Looks accounts up for Spring Security.
 *
 * <p>An unknown address, a disabled account and a registration still awaiting approval are all
 * reported the same way as a wrong password, so the login page cannot be used to discover which
 * addresses are registered.
 */
@Service
public class DatabaseUserDetailsService implements UserDetailsService {

    private final UserRepository users;

    public DatabaseUserDetailsService(UserRepository users) {
        this.users = users;
    }

    @Override
    public UserDetails loadUserByUsername(String email) throws UsernameNotFoundException {
        AppUser user = users.findByEmail(email)
                .orElseThrow(() -> new UsernameNotFoundException("no account for that address"));
        return User.withUsername(user.email())
                .password(user.passwordHash())
                .authorities(List.of(new SimpleGrantedAuthority("ROLE_" + user.role())))
                // A registration nobody has approved yet, or one that was rejected, cannot sign in.
                .disabled(!user.active() || !user.isApproved())
                .build();
    }
}
