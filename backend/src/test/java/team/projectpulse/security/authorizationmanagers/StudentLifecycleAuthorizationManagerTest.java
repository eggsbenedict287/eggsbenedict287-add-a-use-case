package team.projectpulse.security.authorizationmanagers;

import jakarta.servlet.http.HttpServletRequest;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.security.authorization.AuthorizationResult;
import org.springframework.security.web.access.intercept.RequestAuthorizationContext;
import team.projectpulse.student.StudentSecurityService;

import java.util.Map;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.BDDMockito.given;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verifyNoInteractions;

/**
 * Who may deactivate a student (BR-student-lifecycle): the course admin of her course or an instructor assigned to her
 * course section, and nobody else.
 */
@ExtendWith(MockitoExtension.class)
class StudentLifecycleAuthorizationManagerTest {

    @Mock
    StudentSecurityService studentSecurityService;

    @InjectMocks
    StudentLifecycleAuthorizationManager studentLifecycleAuthorizationManager;


    private AuthorizationResult authorize(Map<String, String> variables) {
        return this.studentLifecycleAuthorizationManager.authorize(() -> null,
                new RequestAuthorizationContext(mock(HttpServletRequest.class), variables));
    }

    @Test
    @DisplayName("Admits the course admin of her course")
    void admitsTheCourseAdmin() {
        given(this.studentSecurityService.isCurrentUserAdminOfStudentCourse(4)).willReturn(true);

        assertThat(authorize(Map.of("studentId", "4")).isGranted()).isTrue();
    }

    @Test
    @DisplayName("Admits an instructor assigned to her course section")
    void admitsAnAssignedInstructor() {
        given(this.studentSecurityService.isCurrentUserAdminOfStudentCourse(4)).willReturn(false);
        given(this.studentSecurityService.isCurrentUserInstructorOfStudentSection(4)).willReturn(true);

        assertThat(authorize(Map.of("studentId", "4")).isGranted()).isTrue();
    }

    @Test
    @DisplayName("Denies anyone who is neither")
    void deniesEveryoneElse() {
        given(this.studentSecurityService.isCurrentUserAdminOfStudentCourse(4)).willReturn(false);
        given(this.studentSecurityService.isCurrentUserInstructorOfStudentSection(4)).willReturn(false);

        assertThat(authorize(Map.of("studentId", "4")).isGranted()).isFalse();
    }

    @Test
    @DisplayName("Denies when the route bound no studentId, without asking")
    void deniesWhenTheVariableIsAbsent() {
        assertThat(authorize(Map.of()).isGranted()).isFalse();
        verifyNoInteractions(this.studentSecurityService);
    }

}
