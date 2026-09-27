package io.plotnik.piserver.freewriting.dao;

import java.io.File;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;

/**
 * Ссылка на файл фрирайта.
 */
public class FwDate {

    private static DateTimeFormatter df = DateTimeFormatter.ISO_LOCAL_DATE;

    LocalDate date;
    File path;
    boolean root;

    public FwDate(LocalDate date, File path, boolean root) {
        this.date = date;
        this.path = path;
        this.root = root;
    }

    public LocalDate getDate() {
        return date;
    }

    public File getPath() {
        return path;
    }

    public boolean isRoot() {
        return root;
    }

    public static LocalDate parse(String datestr) throws DateTimeParseException {
        if (datestr == null || !datestr.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") || datestr.startsWith("0000")) {
            throw new DateTimeParseException("Expected a calendar date in YYYY-MM-DD format", datestr == null ? "" : datestr, 0);
        }
        return LocalDate.parse(datestr, df);
    }

    public static String format(LocalDate date) {
        return df.format(date);
    }
}
