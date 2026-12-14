package team.projectpulse.student;

import org.json.JSONObject;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import team.projectpulse.AbstractIntegrationTest;
import team.projectpulse.activity.ActivityRepository;
import team.projectpulse.evaluation.PeerEvaluationRepository;
import team.projectpulse.instructor.Instructor;
import team.projectpulse.instructor.InstructorRepository;
import team.projectpulse.section.Section;
import team.projectpulse.section.SectionRepository;
import team.projectpulse.system.StatusCode;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

/**
 * UC-STU-deactivate-student: the main success scenario for each kind of permitted caller, extension 3a2 (already
 * deactivated), and extension 3b (the caller may not deactivate this student, or there is no such student).
 *
 * <p>Seed: John (j.smith) is in course section 2023-2024 of COSC 40993, whose course admin is Bingyang, and to
 * which Bingyang and Bill are assigned. Jana (j.norton) is in EE Capstone 2024 of EE 30323, whose course admin is
 * Tim, the only instructor assigned to it.
 */
@DisplayName("Integration tests for deactivating a student")
class StudentDeactivationIntegrationTest extends AbstractIntegrationTest {

    private static final int NO_SUCH_ID = 999999;

    @Autowired
    MockMvc mockMvc;

    @Autowired
    StudentRepository studentRepository;

    @Autowired
    InstructorRepository instructorRepository;

    @Autowired
    SectionRepository sectionRepository;

    @Autowired
    ActivityRepository activityRepository;

    @Autowired
    PeerEvaluationRepository evaluationRepository;

    @Value("${api.endpoint.base-url}")
    String baseUrl;

    Student john;

    Student jana;


    @BeforeEach
    void setUp() {
        this.john = this.studentRepository.findAll().stream().filter(s -> s.getEmail().equals("j.smith@abc.edu")).findFirst().orElseThrow();
        this.jana = this.studentRepository.findAll().stream().filter(s -> s.getEmail().equals("j.norton@abc.edu")).findFirst().orElseThrow();
    }

    private String login(String email) throws Exception {
        MvcResult mvcResult = this.mockMvc.perform(post(this.baseUrl + "/users/login").with(httpBasic(email, "123456"))).andReturn();
        JSONObject json = new JSONObject(mvcResult.getResponse().getContentAsString());
        return "Bearer " + json.getJSONObject("data").getString("token");
    }

    private ResultActions deactivate(Integer studentId, String token) throws Exception {
        return this.mockMvc.perform(post(this.baseUrl + "/students/" + studentId + "/deactivation").header(HttpHeaders.AUTHORIZATION, token));
    }

    private long activitiesOf(Student student) {
        return this.activityRepository.findAll().stream().filter(a -> a.getStudent().getId().equals(student.getId())).count();
    }

    private long evaluationsInvolving(Student student) {
        return this.evaluationRepository.findAll().stream()
                .filter(e -> e.getEvaluator().getId().equals(student.getId()) || e.getEvaluatee().getId().equals(student.getId()))
                .count();
    }

    private void assertStillActive(Student student) {
        assertThat(this.studentRepository.findById(student.getId()).orElseThrow().isEnabled()).isTrue();
    }

    // Main success scenario

    @Test
    @DisplayName("Main: an instructor assigned to her course section deactivates her; her team and work are kept")
    void instructorOfHerCourseSectionDeactivatesHer() throws Exception {
        Integer teamIdBefore = this.john.getTeam().getTeamId();
        long activitiesBefore = activitiesOf(this.john);
        long evaluationsBefore = evaluationsInvolving(this.john);

        deactivate(this.john.getId(), login("b.gates@abc.edu"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flag").value(true))
                .andExpect(jsonPath("$.code").value(StatusCode.SUCCESS))
                .andExpect(jsonPath("$.message").value("Deactivate student successfully"))
                .andExpect(jsonPath("$.data.id").value(this.john.getId()))
                .andExpect(jsonPath("$.data.enabled").value(false))
                .andExpect(jsonPath("$.data.teamId").value(teamIdBefore));

        Student after = this.studentRepository.findById(this.john.getId()).orElseThrow();
        assertThat(after.isEnabled()).isFalse();
        assertThat(after.getTeam().getTeamId()).isEqualTo(teamIdBefore);
        assertThat(activitiesOf(after)).isEqualTo(activitiesBefore);
        assertThat(evaluationsInvolving(after)).isEqualTo(evaluationsBefore);
    }

    @Test
    @DisplayName("Main: the course admin of her course deactivates her although not assigned to her course section")
    void courseAdminNotAssignedToHerCourseSectionDeactivatesHer() throws Exception {
        String bingyangToken = login("b.wei@abc.edu");
        Instructor bingyang = this.instructorRepository.findAll().stream().filter(i -> i.getEmail().equals("b.wei@abc.edu")).findFirst().orElseThrow();
        Section johnsSection = this.john.getSection();
        johnsSection.removeInstructor(bingyang);
        this.sectionRepository.saveAndFlush(johnsSection);
        assertThat(johnsSection.getInstructors()).doesNotContain(bingyang);

        deactivate(this.john.getId(), bingyangToken)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flag").value(true))
                .andExpect(jsonPath("$.data.enabled").value(false));

        assertThat(this.studentRepository.findById(this.john.getId()).orElseThrow().isEnabled()).isFalse();
    }

    @Test
    @DisplayName("BR-student-lifecycle: the course admin not assigned to her course section can also reactivate her through the general edit")
    void courseAdminNotAssignedToHerCourseSectionReactivatesHer() throws Exception {
        String bingyangToken = login("b.wei@abc.edu");
        Instructor bingyang = this.instructorRepository.findAll().stream().filter(i -> i.getEmail().equals("b.wei@abc.edu")).findFirst().orElseThrow();
        Section johnsSection = this.john.getSection();
        johnsSection.removeInstructor(bingyang);
        this.sectionRepository.saveAndFlush(johnsSection);

        deactivate(this.john.getId(), bingyangToken).andExpect(status().isOk());

        // The Edit form loads her first, then saves with the status switched back to Active.
        this.mockMvc.perform(get(this.baseUrl + "/students/" + this.john.getId()).header(HttpHeaders.AUTHORIZATION, bingyangToken))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.data.enabled").value(false));

        JSONObject studentDto = new JSONObject()
                .put("id", this.john.getId())
                .put("username", this.john.getUsername())
                .put("firstName", this.john.getFirstName())
                .put("lastName", this.john.getLastName())
                .put("email", this.john.getEmail())
                .put("enabled", true);
        this.mockMvc.perform(put(this.baseUrl + "/students/" + this.john.getId())
                        .header(HttpHeaders.AUTHORIZATION, bingyangToken)
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(studentDto.toString()))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.flag").value(true))
                .andExpect(jsonPath("$.data.enabled").value(true));

        assertStillActive(this.john);
    }

    @Test
    @DisplayName("BR-student-lifecycle: the course admin of another course still may not edit her")
    void courseAdminOfAnotherCourseMayNotEditHer() throws Exception {
        this.mockMvc.perform(get(this.baseUrl + "/students/" + this.jana.getId()).header(HttpHeaders.AUTHORIZATION, login("b.wei@abc.edu")))
                .andExpect(status().isForbidden());
    }

    // Extension 3a2

    @Test
    @DisplayName("3a2: a student who is already deactivated is reported as such and nothing changes")
    void alreadyDeactivatedStudentIsAConflict() throws Exception {
        String billToken = login("b.gates@abc.edu");
        deactivate(this.john.getId(), billToken).andExpect(status().isOk());

        deactivate(this.john.getId(), billToken)
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.flag").value(false))
                .andExpect(jsonPath("$.code").value(StatusCode.CONFLICT))
                .andExpect(jsonPath("$.message").value("John Smith is already deactivated."));
    }

    // Extension 3b

    @Test
    @DisplayName("3b: an instructor of another course section is denied")
    void instructorOfAnotherCourseSectionIsDenied() throws Exception {
        deactivate(this.jana.getId(), login("b.gates@abc.edu"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(StatusCode.FORBIDDEN));
        assertStillActive(this.jana);
    }

    @Test
    @DisplayName("3b: the course admin of another course, not assigned to her course section, is denied")
    void courseAdminOfAnotherCourseIsDenied() throws Exception {
        deactivate(this.jana.getId(), login("b.wei@abc.edu"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(StatusCode.FORBIDDEN));
        assertStillActive(this.jana);

        deactivate(this.john.getId(), login("t.cook@abc.edu"))
                .andExpect(status().isForbidden());
        assertStillActive(this.john);
    }

    @Test
    @DisplayName("3b: a student may not deactivate another student")
    void anotherStudentIsDenied() throws Exception {
        deactivate(this.john.getId(), login("e.hudson@abc.edu"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(StatusCode.FORBIDDEN));
        assertStillActive(this.john);
    }

    @Test
    @DisplayName("3b: a student may not deactivate herself")
    void studentHerselfIsDenied() throws Exception {
        deactivate(this.john.getId(), login("j.smith@abc.edu"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(StatusCode.FORBIDDEN));
        assertStillActive(this.john);
    }

    @Test
    @DisplayName("3b: an id that names no student is denied, not reported as missing")
    void unknownStudentIsDenied() throws Exception {
        deactivate(NO_SUCH_ID, login("b.wei@abc.edu"))
                .andExpect(status().isForbidden())
                .andExpect(jsonPath("$.code").value(StatusCode.FORBIDDEN));
    }

    @Test
    @DisplayName("3b: an instructor's id is not a student, so it is denied (BR-instructor-lifecycle stays out of reach)")
    void instructorIdIsDenied() throws Exception {
        Instructor bill = this.instructorRepository.findAll().stream().filter(i -> i.getEmail().equals("b.gates@abc.edu")).findFirst().orElseThrow();

        deactivate(bill.getId(), login("b.wei@abc.edu"))
                .andExpect(status().isForbidden());
        assertThat(this.instructorRepository.findById(bill.getId()).orElseThrow().isEnabled()).isTrue();
    }

}
