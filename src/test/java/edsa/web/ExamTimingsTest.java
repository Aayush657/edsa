package edsa.web;

import static org.hamcrest.Matchers.containsString;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.csrf;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.user;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.flash;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.core.Exam;
import edsa.core.ExamData;
import edsa.core.ExamMode;
import edsa.core.ExamSlot;
import edsa.core.Faculty;
import edsa.core.Post;
import edsa.core.Room;
import edsa.core.Student;
import edsa.data.ExamTimingRepository;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Exam timings: only the examination office changes a paper's date and start, and the engine
 * refuses any time that clashes. Faculty, senior or junior, cannot change them.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class ExamTimingsTest {

    private static final LocalDate DAY = LocalDate.of(2026, 12, 7);
    private static final String JUNIOR = "junior@thapar.edu";
    private static final String SENIOR = "senior@thapar.edu";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Workspace workspace;

    @Autowired
    private TimingWorkflow timings;

    @Autowired
    private ExamTimingRepository repository;

    @Autowired
    private JdbcTemplate jdbc;

    /**
     * Two CSE papers sat by the same twelve students, CS301 at 09:00 and CS302 at 14:00, staffed by
     * ECE and ME faculty. F09 is a junior CSE teacher, F10 an ECE teacher; both have accounts.
     */
    @BeforeEach
    void session() {
        jdbc.update("DELETE FROM exam_timing");
        jdbc.update("DELETE FROM app_user");
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status, faculty_id) "
                + "VALUES (?, 'x', 'Junior', 'PROFESSOR', TRUE, 'APPROVED', 'F09')", JUNIOR);
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status, faculty_id) "
                + "VALUES (?, 'x', 'Senior', 'SENIOR', TRUE, 'APPROVED', 'F01')", SENIOR);
        jdbc.update("INSERT INTO app_user (email, password_hash, display_name, role, active, status, faculty_id) "
                + "VALUES ('ece@thapar.edu', 'x', 'ECE', 'PROFESSOR', TRUE, 'APPROVED', 'F10')");

        List<Student> students = new ArrayList<>();
        for (int index = 1; index <= 12; index++) {
            students.add(new Student("S" + index, "Student " + index, "CSE", Set.of("CS301", "CS302")));
        }
        List<Faculty> faculty = List.of(
                new Faculty("F01", "Prof One", "ECE", Post.PROFESSOR),
                new Faculty("F02", "Dr Two", "ECE", Post.ASSISTANT_PROFESSOR),
                new Faculty("F03", "Prof Three", "ME", Post.PROFESSOR),
                new Faculty("F04", "Dr Four", "ME", Post.ASSOCIATE_PROFESSOR),
                new Faculty("F09", "Dr Junior", "CSE", Post.ASSISTANT_PROFESSOR),
                new Faculty("F10", "Dr Other", "ECE", Post.ASSISTANT_PROFESSOR));
        List<Room> rooms = List.of(Room.ofCapacity("R1", "Room 1", 30, "Block A"),
                Room.ofCapacity("R2", "Room 2", 30, "Block A"));
        List<Exam> exams = List.of(
                new Exam("E1", "CS301", "Data Structures", DAY, LocalTime.of(9, 0), null, "CSE"),
                new Exam("E2", "CS302", "Operating Systems", DAY, LocalTime.of(14, 0), null, "CSE"));
        workspace.setMode(ExamMode.ENDSEM);
        workspace.setData(new ExamData(students, rooms, faculty, exams));
    }

    @AfterEach
    void noTimingsLeftBehind() {
        jdbc.update("DELETE FROM exam_timing");
        workspace.setMode(ExamMode.ENDSEM);
        workspace.setData(null);
    }

    private ExamSlot slot(String examId) {
        return workspace.result().plan().slot(examId);
    }

    private static final String BOSS = "boss@thapar.edu";

    @Test
    void anAdministratorSetsAPapersDateAndStart() {
        timings.set(BOSS, "E2", DAY.plusDays(2), LocalTime.of(9, 30));

        assertEquals(DAY.plusDays(2), slot("E2").getDate());
        assertEquals(LocalTime.of(9, 30), slot("E2").getStartTime());
    }

    @Test
    void aTimeThatMakesAStudentSitTwoPapersAtOnceIsRefusedWithTheReason() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> timings.set(BOSS, "E2", DAY, LocalTime.of(10, 0)));

        assertTrue(refused.getMessage().startsWith("That time is not available"), refused.getMessage());
        assertTrue(refused.getMessage().contains("already sitting another paper"), refused.getMessage());
        assertEquals(LocalTime.of(14, 0), slot("E2").getStartTime(), "the timetable is unchanged");
        assertTrue(repository.inForce(ExamMode.ENDSEM).isEmpty(), "nothing was stored");
    }

    @Test
    void aTimeOutsideTheExamHallsHoursIsRefused() {
        IllegalArgumentException refused = assertThrows(IllegalArgumentException.class,
                () -> timings.set(BOSS, "E2", DAY.plusDays(1), LocalTime.of(17, 0)));

        assertTrue(refused.getMessage().contains("not available"), refused.getMessage());
    }

    @Test
    void eachModeKeepsItsOwnTimetable() {
        timings.set(BOSS, "E2", DAY.plusDays(2), LocalTime.of(9, 30));

        workspace.setMode(ExamMode.QUIZ);

        assertEquals(DAY, slot("E2").getDate(), "the Endsem change does not move the quiz");
    }

    @Test
    void theTimingStillAppliesAfterTheSessionIsReplanned() {
        timings.set(BOSS, "E2", DAY.plusDays(2), LocalTime.of(9, 30));

        workspace.compute();

        assertEquals(DAY.plusDays(2), slot("E2").getDate());
    }

    // Only the examination office, enforced on the server

    @Test
    void anAdministratorSetsATimeThroughThePage() throws Exception {
        mvc.perform(get("/timings").with(user(BOSS).roles("ADMIN")))
                .andExpect(status().isOk())
                .andExpect(content().string(containsString("Change a paper")));
        mvc.perform(post("/timings").with(csrf()).with(user(BOSS).roles("ADMIN"))
                        .param("examId", "E1").param("date", DAY.plusDays(1).toString()).param("start", "09:00"))
                .andExpect(flash().attribute("notice", containsString("Scheduled")));

        assertEquals(DAY.plusDays(1), slot("E1").getDate());
    }

    @Test
    void neitherSeniorNorJuniorFacultyCanChangeATime() throws Exception {
        for (var who : List.of(user(JUNIOR).roles("PROFESSOR"), user(SENIOR).roles("SENIOR"))) {
            mvc.perform(get("/timings").with(who)).andExpect(status().isForbidden());
            mvc.perform(post("/timings").with(csrf()).with(who)
                            .param("examId", "E1").param("date", DAY.plusDays(1).toString()).param("start", "09:00"))
                    .andExpect(status().isForbidden());
        }

        assertEquals(DAY, slot("E1").getDate());
        assertTrue(repository.recent(10).isEmpty(), "nothing was stored");
    }

    @Test
    void facultyAreNotShownTheExamTimingsTab() throws Exception {
        mvc.perform(get("/").with(user(SENIOR).roles("SENIOR")))
                .andExpect(content().string(org.hamcrest.Matchers.not(containsString("href=\"/timings\""))));
        mvc.perform(get("/").with(user(BOSS).roles("ADMIN")))
                .andExpect(content().string(containsString("href=\"/timings\"")));
    }
}
