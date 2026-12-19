package ti4.spring.api.combatodds;

import lombok.Getter;
import org.springframework.http.HttpStatus;

@Getter
public class CombatOddsRefusedException extends RuntimeException {

    private final HttpStatus status;

    private CombatOddsRefusedException(HttpStatus status, String message) {
        super(message);
        this.status = status;
    }

    static CombatOddsRefusedException badRequest(String message) {
        return new CombatOddsRefusedException(HttpStatus.BAD_REQUEST, message);
    }

    static CombatOddsRefusedException unprocessable(String message) {
        return new CombatOddsRefusedException(HttpStatus.UNPROCESSABLE_ENTITY, message);
    }
}
