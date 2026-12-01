package edsa.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edsa.data.SampleData;

import java.io.ByteArrayInputStream;

import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * The plan downloads as a workbook a professor can circulate.
 *
 * <p>The session is loaded straight into the workspace rather than through {@code /data/sample},
 * because importing is the coordinator's job while downloading is not: this is a test about the
 * download, and loading it directly also stops it depending on what another test class left
 * behind in the shared workspace.
 */
@SpringBootTest
@AutoConfigureMockMvc
@ActiveProfiles("test")
class PlanExportTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Workspace workspace;

    @Autowired
    private org.springframework.jdbc.core.JdbcTemplate jdbc;

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void theAdministrativeWorkbookHasEverySheetTheOfficeNeeds() throws Exception {
        workspace.setData(SampleData.load());
        jdbc.update("DELETE FROM duty_point");
        jdbc.update("INSERT INTO duty_point (faculty_id, faculty_name, points, kind, status, duty_key, reason) "
                + "VALUES ('F02', 'Dr. Anil Kulkarni', 1.5, 'EMERGENCY', 'VERIFIED', 'DUTY:E1:R101', 'Emergency cover')");

        byte[] body = mvc.perform(get("/exam-plan.xlsx"))
                .andExpect(status().isOk())
                .andReturn().getResponse().getContentAsByteArray();

        try (XSSFWorkbook book = new XSSFWorkbook(new ByteArrayInputStream(body))) {
            assertEquals(6, book.getNumberOfSheets(), "Timetable, Seating Matrix, Seating, Duties, Workload, Credits");
            for (String sheet : java.util.List.of("Timetable", "Seating Matrix", "Seating", "Duties", "Workload", "Credits")) {
                assertTrue(book.getSheet(sheet).getLastRowNum() > 0, sheet + " has rows");
            }
            assertEquals("Exam", book.getSheet("Timetable").getRow(0).getCell(0).getStringCellValue());
            assertEquals("Student", book.getSheet("Seating").getRow(0).getCell(10).getStringCellValue());
            assertEquals("Leave credits", book.getSheet("Credits").getRow(0).getCell(9).getStringCellValue());

            boolean creditListed = false;
            for (org.apache.poi.ss.usermodel.Row row : book.getSheet("Credits")) {
                creditListed |= "F02".equals(row.getCell(0).getStringCellValue())
                        && "+1.5".equals(row.getCell(7).getStringCellValue());
            }
            assertTrue(creditListed, "F02's verified emergency-cover credit is in the Credits sheet");
        } finally {
            jdbc.update("DELETE FROM duty_point");
        }
    }

    @Test
    @WithMockUser(username = "professor@thapar.edu", roles = "PROFESSOR")
    void aProfessorCannotDownloadTheAdministrativeWorkbookOrTheSeatingList() throws Exception {
        workspace.setData(SampleData.load());

        mvc.perform(get("/exam-plan.xlsx")).andExpect(status().isForbidden());
        mvc.perform(get("/seating-plan.csv")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "senior@thapar.edu", roles = "SENIOR")
    void seniorFacultyCannotDownloadItEither() throws Exception {
        workspace.setData(SampleData.load());

        mvc.perform(get("/exam-plan.xlsx")).andExpect(status().isForbidden());
    }

    @Test
    @WithMockUser(username = "boss@thapar.edu", roles = "ADMIN")
    void theDownloadIsRefusedBeforeAnythingIsPlanned() throws Exception {
        workspace.setData(null);

        mvc.perform(get("/exam-plan.xlsx")).andExpect(status().isNotFound());
    }
}
