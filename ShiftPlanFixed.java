import java.io.FileWriter;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public class ShiftPlanFixed {

    static final double НОРМА_ЧАСОВ_СМЕНЫ = 10.0;
    static final double ДОПУСК_ЧАСОВ = 1e-6;
    static final DateTimeFormatter ФОРМАТ_ДАТЫ = DateTimeFormatter.ofPattern("dd.MM.yyyy");
    static final List<String> log = Collections.synchronizedList(new ArrayList<>());
    static final Object ЗАПИСЬ_НАРЯДА = new Object();
    static final Path ФАЙЛ_НАРЯДА = Path.of("наряд.txt");

    static int failedChecks;

    public static void main(String[] args) throws Exception {
        List<Brigade> characterizing = List.of(
                new Brigade("Иванов", 8.0, true),
                new Brigade("Петров", 7.5, true),
                new Brigade("Сидоров", 6.0, true));
        check("допустимые данные дают тот же наряд, что исходная версия",
                "Иванов; Петров; ".equals(make(new ArrayList<>(characterizing), 2)));

        String atLimit = make(List.of(
                new Brigade("Иванов", 10.0, true),
                new Brigade("Петров", 10.0, true)), 2);
        double hoursWithinTolerance = 10.0 + 1e-10;
        String noisyLimit = make(List.of(
                new Brigade("Иванов", hoursWithinTolerance, true),
                new Brigade("Петров", 11.0, true)), 1);
        check("граница 10 часов включена, погрешность у нормы не отсеивает",
                hoursWithinTolerance > 10.0
                        && "Иванов; Петров; ".equals(atLimit)
                        && "Иванов; ".equals(noisyLimit));

        List<Brigade> source = new ArrayList<>();
        source.add(new Brigade("Иванов", 11.0, true));
        source.add(new Brigade("Петров", 0.0, true));
        source.add(new Brigade("Сидоров", 4.5, false));
        source.add(new Brigade("Козлов", 8.0, true));
        String filtered = make(source, 2);
        check("отсев не меняет исходный список и оставляет Петрова и Козлова",
                "Петров; Козлов; ".equals(filtered)
                        && source.size() == 4
                        && "Иванов".equals(source.get(0).lastName())
                        && "Сидоров".equals(source.get(2).lastName()));

        make(List.of(new Brigade("Иванов", 8.0, true)), 1);
        String fileBeforeRefusal = Files.readString(ФАЙЛ_НАРЯДА);
        int logBeforeRefusal = log.size();
        Throwable shortage = thrownBy(() -> make(List.of(
                new Brigade("Иванов", 11.0, true),
                new Brigade("Петров", 0.0, true),
                new Brigade("Сидоров", 4.5, false),
                new Brigade("Козлов", 8.0, true)), 3));
        check("нехватка бригад — IllegalArgumentException, файл и журнал не меняются",
                shortage instanceof IllegalArgumentException
                        && fileBeforeRefusal.equals(Files.readString(ФАЙЛ_НАРЯДА))
                        && log.size() == logBeforeRefusal);

        Throwable missingList = thrownBy(() -> make(null, 1));
        Throwable negativeNeed = thrownBy(() -> make(List.of(new Brigade("Иванов", 8.0, true)), -1));
        check("список null и отрицательное число бригад отклоняются",
                missingList instanceof IllegalArgumentException
                        && negativeNeed instanceof IllegalArgumentException);

        String roster = make(List.of(new Brigade("Козлов", 8.0, true)), 1);
        String stored = Files.readString(ФАЙЛ_НАРЯДА);
        String journalLine = log.get(log.size() - 1);
        check("файл содержит возвращённую строку, журнал пишется после записи",
                "Козлов; ".equals(roster)
                        && roster.equals(stored)
                        && journalLine.equals(LocalDate.now().format(ФОРМАТ_ДАТЫ) + " наряд сформирован"));

        Throwable negativeHours = thrownBy(() -> new Brigade("Иванов", -5.0, true));
        Throwable blankName = thrownBy(() -> new Brigade("  ", 8.0, true));
        check("отрицательные часы и пустая фамилия отклоняются",
                negativeHours instanceof IllegalArgumentException
                        && blankName instanceof IllegalArgumentException);

        String[] concurrentResults = new String[2];
        Throwable[] concurrentErrors = new Throwable[2];
        int logBeforeConcurrent = log.size();
        Thread first = new Thread(() -> {
            try {
                concurrentResults[0] = make(List.of(new Brigade("Иванов", 8.0, true)), 1);
            } catch (Throwable error) {
                concurrentErrors[0] = error;
            }
        });
        Thread second = new Thread(() -> {
            try {
                concurrentResults[1] = make(List.of(new Brigade("Петров", 8.0, true)), 1);
            } catch (Throwable error) {
                concurrentErrors[1] = error;
            }
        });
        first.start();
        second.start();
        first.join();
        second.join();
        check("одновременные вызовы возвращают каждый свой наряд",
                concurrentErrors[0] == null
                        && concurrentErrors[1] == null
                        && "Иванов; ".equals(concurrentResults[0])
                        && "Петров; ".equals(concurrentResults[1])
                        && log.size() == logBeforeConcurrent + 2);

        if (failedChecks > 0) {
            throw new AssertionError("не пройдено проверок: " + failedChecks);
        }
        System.out.println();
        System.out.println("Все проверки пройдены.");
    }

    public static String make(List<Brigade> brigades, int need) {
        if (brigades == null) {
            throw new IllegalArgumentException("список бригад не задан");
        }
        if (need < 1) {
            throw new IllegalArgumentException(
                    "в наряде должна быть хотя бы одна бригада, получено " + need);
        }

        List<Brigade> selected = new ArrayList<>();
        for (Brigade brigade : brigades) {
            if (brigade == null) {
                throw new IllegalArgumentException("в списке бригад есть пустая запись");
            }
            if (withinShiftLimit(brigade.hoursPerShift()) && brigade.admitted()) {
                selected.add(brigade);
            }
        }

        if (selected.size() < need) {
            throw new IllegalArgumentException(
                    "недостаточно допущенных бригад: есть " + selected.size() + ", требуется " + need);
        }

        String result = "";
        for (int i = 0; i < need; i++) {
            result = result + selected.get(i).lastName() + "; ";
        }

        synchronized (ЗАПИСЬ_НАРЯДА) {
            try (FileWriter writer = new FileWriter(ФАЙЛ_НАРЯДА.toFile(), StandardCharsets.UTF_8)) {
                writer.write(result);
            } catch (IOException exception) {
                throw new UncheckedIOException("не удалось записать файл наряда", exception);
            }
            log.add(LocalDate.now().format(ФОРМАТ_ДАТЫ) + " наряд сформирован");
        }
        return result;
    }

    static boolean withinShiftLimit(double hours) {
        return hours <= НОРМА_ЧАСОВ_СМЕНЫ + ДОПУСК_ЧАСОВ;
    }

    static Throwable thrownBy(Runnable action) {
        try {
            action.run();
        } catch (Throwable error) {
            return error;
        }
        return null;
    }

    static void check(String checkName, boolean passed) {
        System.out.println((passed ? "[OK]   " : "[FAIL] ") + checkName);
        if (!passed) {
            failedChecks++;
        }
    }
}

class Brigade {
    private final String lastName;
    private final double hoursPerShift;
    private final boolean admitted;

    Brigade(String lastName, double hoursPerShift, boolean admitted) {
        if (lastName == null || lastName.isBlank()) {
            throw new IllegalArgumentException("фамилия бригады не задана");
        }
        if (Double.isNaN(hoursPerShift) || hoursPerShift < 0) {
            throw new IllegalArgumentException(
                    "часы смены должны быть неотрицательным числом, получено " + hoursPerShift);
        }
        this.lastName = lastName;
        this.hoursPerShift = hoursPerShift;
        this.admitted = admitted;
    }

    String lastName() {
        return lastName;
    }

    double hoursPerShift() {
        return hoursPerShift;
    }

    boolean admitted() {
        return admitted;
    }
}
