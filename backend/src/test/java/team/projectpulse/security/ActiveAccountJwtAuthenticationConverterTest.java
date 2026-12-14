package team.projectpulse.security;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authentication.AbstractAuthenticationToken;
import org.springframework.security.authentication.DisabledException;
import org.springframework.security.core.GrantedAuthority;
import org.springframework.security.oauth2.jwt.Jwt;
import team.projectpulse.student.Student;
import team.projectpulse.user.UserRepository;

import java.time.Instant;
import java.util.Optional;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.verifyNoInteractions;

@ExtendWith(MockitoExtension.class)
class ActiveAccountJwtAuthenticationConverterTest {

    @Mock
    UserRepository userRepository;


    private ActiveAccountJwtAuthenticationConverter converter() {
        return new ActiveAccountJwtAuthenticationConverter(this.userRepository);
    }

    private static Jwt jwtWithUserId(Object userId) {
        Jwt.Builder builder = Jwt.withTokenValue("token")
                .header("alg", "RS256")
                .subject("someone@abc.edu")
                .issuedAt(Instant.now())
                .expiresAt(Instant.now().plusSeconds(60))
                .claim("authorities", "ROLE_student");
        if (userId != null) {
            builder.claim("userId", userId);
        }
        return builder.build();
    }

    private static Student student(boolean enabled) {
        return new Student("j.smith@abc.edu", "John", "Smith", "j.smith@abc.edu", "123456", enabled, "student");
    }

    @Test
    @DisplayName("An active account is authenticated with the authorities its token carries")
    void activeAccountIsAuthenticated() {
        given(this.userRepository.findById(4)).willReturn(Optional.of(student(true)));

        AbstractAuthenticationToken authentication = converter().convert(jwtWithUserId(4L));

        assertThat(authentication).isNotNull();
        assertThat(authentication.getAuthorities()).extracting(GrantedAuthority::getAuthority).contains("ROLE_student");
    }

    @Test
    @DisplayName("A deactivated account is refused although its token is still valid (FR-SEC-active-account)")
    void deactivatedAccountIsRefused() {
        given(this.userRepository.findById(4)).willReturn(Optional.of(student(false)));

        assertThatThrownBy(() -> converter().convert(jwtWithUserId(4L))).isInstanceOf(DisabledException.class);
    }

    @Test
    @DisplayName("A token whose account no longer exists is refused")
    void missingAccountIsRefused() {
        given(this.userRepository.findById(4)).willReturn(Optional.empty());

        assertThatThrownBy(() -> converter().convert(jwtWithUserId(4L))).isInstanceOf(DisabledException.class);
    }

    @Test
    @DisplayName("A token with no usable userId claim is refused without a lookup")
    void tokenWithoutAUserIdIsRefused() {
        assertThatThrownBy(() -> converter().convert(jwtWithUserId(null))).isInstanceOf(DisabledException.class);
        assertThatThrownBy(() -> converter().convert(jwtWithUserId("not-a-number"))).isInstanceOf(DisabledException.class);
        verifyNoInteractions(this.userRepository);
    }

}
