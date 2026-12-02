package edsa.auth;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Configuration;

/** How sign-in failures are throttled, and how long a password link lasts. */
@Configuration
@ConfigurationProperties(prefix = "edsa.accounts")
public class AccountProperties {

    /**
     * Failed sign-ins tolerated from one address, or one caller, before a short pause.
     *
     * <p>Ten is well above anybody's honest fumbling and far below what guessing a password
     * needs.
     */
    private int loginMaxAttempts = 10;

    /** How long the pause lasts. Deliberately short — see {@code LoginAttempts}. */
    private int loginCooldownSeconds = 60;

    /** Failures older than this are forgotten, so an honest user is never carrying a tally. */
    private int loginWindowSeconds = 300;

    /** How long a password link the office hands out stays usable. */
    private int linkValidHours = 72;

    public int getLinkValidHours() {
        return linkValidHours;
    }

    public void setLinkValidHours(int linkValidHours) {
        this.linkValidHours = linkValidHours;
    }

    public int getLoginMaxAttempts() {
        return loginMaxAttempts;
    }

    public void setLoginMaxAttempts(int loginMaxAttempts) {
        this.loginMaxAttempts = loginMaxAttempts;
    }

    public int getLoginCooldownSeconds() {
        return loginCooldownSeconds;
    }

    public void setLoginCooldownSeconds(int loginCooldownSeconds) {
        this.loginCooldownSeconds = loginCooldownSeconds;
    }

    public int getLoginWindowSeconds() {
        return loginWindowSeconds;
    }

    public void setLoginWindowSeconds(int loginWindowSeconds) {
        this.loginWindowSeconds = loginWindowSeconds;
    }
}
