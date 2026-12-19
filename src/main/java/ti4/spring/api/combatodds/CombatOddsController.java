package ti4.spring.api.combatodds;

import lombok.RequiredArgsConstructor;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import ti4.spring.context.RequestContext;
import ti4.spring.context.SetupRequestContext;

@RequiredArgsConstructor
@RestController
@RequestMapping("/api/game/{gameName}/combat-odds")
public class CombatOddsController {

    private final CombatOddsWebService combatOddsWebService;

    @PostMapping
    @SetupRequestContext(save = false)
    @PreAuthorize("@security.canAccessGame(#gameName)")
    public CombatOddsResponse simulate(@PathVariable String gameName, @RequestBody CombatOddsRequest request) {
        return combatOddsWebService.simulate(RequestContext.getGame(), request);
    }

    @PostMapping("/options")
    @SetupRequestContext(save = false)
    @PreAuthorize("@security.canAccessGame(#gameName)")
    public CombatOddsOptions options(@PathVariable String gameName, @RequestBody CombatOddsRequest request) {
        return combatOddsWebService.options(RequestContext.getGame(), request);
    }

    @ExceptionHandler(CombatOddsRefusedException.class)
    public ResponseEntity<String> refused(CombatOddsRefusedException exception) {
        return ResponseEntity.status(exception.getStatus()).body(exception.getMessage());
    }
}
