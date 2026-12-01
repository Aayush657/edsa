package edsa.core;

import java.time.LocalDate;
import java.time.LocalTime;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * A date and start time chosen for one paper under one mode, replacing what the workbook said.
 *
 * <p>Each mode keeps its own timetable: a quiz set for Tuesday morning does not move the same
 * paper's Endsem. The timetable itself is still built by {@link TimetableScheduler} — a timing
 * only changes the input it plans from, so every room, student and invigilator rule is applied
 * exactly as for the workbook's own times.
 */
public record ExamTiming(String examId, String subjectCode, ExamMode mode, LocalDate date, LocalTime start) {

    /**
     * The data with these timings in force for {@code mode}. Later timings for the same exam win.
     * A timing whose exam id now names a different paper — a later workbook reused the id — is
     * ignored rather than moving the wrong exam.
     */
    public static ExamData applyAll(ExamData data, ExamMode mode, List<ExamTiming> timings) {
        Map<String, ExamTiming> latest = new LinkedHashMap<>();
        for (ExamTiming timing : timings) {
            if (timing.mode() == mode) {
                latest.put(timing.examId(), timing);
            }
        }
        if (latest.isEmpty()) {
            return data;
        }
        List<Exam> exams = new ArrayList<>();
        for (Exam exam : data.exams()) {
            ExamTiming timing = latest.get(exam.getId());
            boolean applies = timing != null && timing.subjectCode().equals(exam.getSubjectCode());
            exams.add(applies
                    ? new Exam(exam.getId(), exam.getSubjectCode(), exam.getSubjectName(), timing.date(),
                    timing.start(), exam.getDurationOverrideMinutes().orElse(null), exam.getDepartment())
                    : exam);
        }
        return new ExamData(data.students(), data.rooms(), data.faculty(), exams);
    }
}
