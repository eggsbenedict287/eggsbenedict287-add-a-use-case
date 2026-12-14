package team.projectpulse.security;

import org.springframework.core.convert.converter.Converter;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationConverter;
import org.springframework.security.oauth2.server.resource.authentication.JwtGrantedAuthoritiesConverter;
import org.springframework.stereotype.Component;
import team.projectpulse.user.PeerEvaluationUser;
import team.projectpulse.user.UserRepository;

/**
 * Turns a verified bearer token into an authentication, but only for an account that still exists and is active
 * (FR-SEC-active-account).
 *
 * <p>Sign-in already refuses a deactivated account, but a token issued before the deactivation stays
 * cryptographically valid until it expires. Checking the account here, on every authenticated request, ends a
 * deactivated user's access at her next request instead of at her next sign-in (BR-deactivated-student,
 * BR-instructor-lifecycle). The cost is one primary-key read per request.
 *
 * <p>A {@link DisabledException} thrown here reaches {@code CustomBearerTokenAuthenticationEntryPoint}, which
 * resolves it through {@code ExceptionHandlerAdvice} to a 401.
 */
@Component
public class ActiveAccountJwtAuthenticationConverter implements Converter<Jwt, AbstractAuthenticationToken> {

    private final UserRepository userRepository;

    private final JwtAuthenticationConverter delegate;


    public ActiveAccountJwtAuthenticationConverter(UserRepository userRepository) {
        this.userRepository = userRepository;

        // Authorities are carried in a custom "authorities" claim, with no prefix (JwtProvider writes "ROLE_...").
        JwtGrantedAuthoritiesConverter jwtGrantedAuthoritiesConverter = new JwtGrantedAuthoritiesConverter();
        jwtGrantedAuthoritiesConverter.setAuthoritiesClaimName("authorities");
        jwtGrantedAuthoritiesConverter.setAuthorityPrefix("");

        this.delegate = new JwtAuthenticationConverter();
        this.delegate.setJwtGrantedAuthoritiesConverter(jwtGrantedAuthoritiesConverter);
    }

    @Override
    public AbstractAuthenticationToken convert(Jwt jwt) {
        Integer userId = readUserId(jwt);
        boolean active = userId != null && this.userRepository.findById(userId)
                .map(PeerEvaluationUser::isEnabled)
                .orElse(false);
        if (!active) {
            throw new DisabledException("This account is deactivated or no longer exists.");
        }
        return this.delegate.convert(jwt);
    }

    private static Integer readUserId(Jwt jwt) {
        Object claim = jwt.getClaim("userId");
        if (claim instanceof Number number) return number.intValue();
        if (claim instanceof String string) {
            try {
                return Integer.valueOf(string);
            } catch (NumberFormatException e) {
                return null;
            }
        }
        return null;
    }

}
