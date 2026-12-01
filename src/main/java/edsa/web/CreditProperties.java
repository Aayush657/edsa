package edsa.web;

import edsa.core.CreditRules;

import java.math.BigDecimal;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** The credit amounts, from {@code edsa.credits.*} in application.properties. */
@Configuration
@ConfigurationProperties(prefix = "edsa.credits")
public class CreditProperties {

    private BigDecimal voluntaryDuty = BigDecimal.ONE;
    private BigDecimal emergencyCover = new BigDecimal("1.5");
    private BigDecimal missedDuty = new BigDecimal("-1");
    private BigDecimal perLeaveCredit = new BigDecimal("5");

    @Bean
    public CreditRules creditRules() {
        return new CreditRules(voluntaryDuty, emergencyCover, missedDuty, perLeaveCredit);
    }

    public BigDecimal getVoluntaryDuty() {
        return voluntaryDuty;
    }

    public void setVoluntaryDuty(BigDecimal voluntaryDuty) {
        this.voluntaryDuty = voluntaryDuty;
    }

    public BigDecimal getEmergencyCover() {
        return emergencyCover;
    }

    public void setEmergencyCover(BigDecimal emergencyCover) {
        this.emergencyCover = emergencyCover;
    }

    public BigDecimal getMissedDuty() {
        return missedDuty;
    }

    public void setMissedDuty(BigDecimal missedDuty) {
        this.missedDuty = missedDuty;
    }

    public BigDecimal getPerLeaveCredit() {
        return perLeaveCredit;
    }

    public void setPerLeaveCredit(BigDecimal perLeaveCredit) {
        this.perLeaveCredit = perLeaveCredit;
    }
}
