/*
 * Copyright (C) By the Author
 * Author    Yura Krymlov
 * Created   2026-12
 */
package org.gaurabda;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import javax.xml.parsers.DocumentBuilderFactory;
import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.Reader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.YearMonth;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Properties;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Regression of the OLD Ekadasi app (ekadasi-android-ii, release 7.KE / versionCode 262) against GCal:
 * what the app SHOWS after its own processing, not what GCal gives.
 * <p>
 * The app's year export into a device calendar (GCalExpActivity / GCalExport) was dumped from an emulator
 * (release R8 build, place "Київ, Україна" = the uk default: 50.4501, 30.5234, Europe/Kiev,
 * dst 3x0x5x0x10x0x5x0, default preferences) into etc/ekadasi-app/Kyiv/kyiv-&lt;year&gt;-&lt;lang&gt;.tsv.
 * Here the same calendar is computed by this DLL with the same month-by-month query (= the dumps in
 * etc/GcalFiles/gcal-11j/Kyiv, see {@link GCalGoldenTest}), and every event the app should write is rebuilt
 * from the XML by the app's export rules, then compared field by field:
 * <ul>
 * <li>the title and description: festival ids mapped to the shown names (all_events_ids.txt line N =
 * event_names_&lt;lang&gt;.txt line N), the favourite festival for the title, the Purnima Caturmasya
 * system and "&lt;masa&gt; begins/ends" added by the app;</li>
 * <li>the start and end, to the minute, in Europe/Kiev with its DST: Ekadasi fast from arunodaya to the
 * next day's parana, parana window, fast till noon/sunset/moonrise, festivals sunrise..noon;</li>
 * <li>all-day events, and that no day is missing or extra.</li>
 * </ul>
 * Rules of the app that look questionable are not failures: they are written to
 * target/ekadasi-app/*-observations.txt (see the report of 2026-12-05).
 *
 * @author Yura Krymlov
 * @version 1.0, 2026-12
 */
public class EkadasiAppKyivTest extends AGaurabdaTest {

    static final File APP = new File("etc/ekadasi-app");
    static final File OUT = new File(System.getProperty("buildDir", "target"), "ekadasi-app");
    static final ZoneId KYIV = ZoneId.of("Europe/Kiev");
    static final DateTimeFormatter GCAL_DATE = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH);
    static final DateTimeFormatter SHOW = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm");
    static final Pattern TSV = Pattern.compile("kyiv-(\\d{4})-([a-z]{2})\\.tsv");

    static Stream<Arguments> exports() {
        final List<Arguments> list = new ArrayList<>();
        final String[] names = new File(APP, "Kyiv").list();
        if (null != names) {
            Arrays.sort(names);
            for (String name : names) {
                final Matcher m = TSV.matcher(name);
                if (m.matches()) list.add(Arguments.of(Integer.parseInt(m.group(1)), m.group(2)));
            }
        }
        return list.stream();
    }

    @ParameterizedTest(name = "Kyiv {0} {1}")
    @MethodSource("exports")
    void testAppExportAsGCal(int year, String lang) throws Exception {
        final Names names = new Names(lang);
        final List<String> observations = new ArrayList<>();
        final Map<LocalDate, Event> expected = new TreeMap<>();

        for (int month = 1; month <= 12; month++) { // the app exports a year month by month
            final YearMonth ym = YearMonth.of(year, month);
            final String query = new GCalKyivTest().makeGCalQuery(year, month, ym.lengthOfMonth());
            final List<Day> days = parse(GCalManager.nativeGCal4Query(query));
            assertEquals(ym.lengthOfMonth(), days.size(), query);

            for (int i = 0; i < days.size(); i++) {
                final Day next = i + 1 < days.size() ? days.get(i + 1) : null;
                final Event event = export(days.get(i), next, names, observations);
                if (null != event) expected.put(event.date, event);
            }
        }

        final Map<LocalDate, Event> actual = readApp(new File(APP, "Kyiv/kyiv-" + year + "-" + lang + ".tsv"));
        final List<String> diffs = new ArrayList<>();
        final Set<LocalDate> dates = new LinkedHashSet<>(expected.keySet());
        dates.addAll(actual.keySet());

        for (LocalDate date : new java.util.TreeSet<>(dates)) {
            final Event exp = expected.get(date), act = actual.get(date);
            if (null == act) diffs.add(date + " MISSING in app: " + exp);
            else if (null == exp) diffs.add(date + " EXTRA in app: " + act);
            else {
                final String d = exp.diff(act);
                if (null != d) diffs.add(date + " " + d);
            }
        }

        OUT.mkdirs();
        final String base = "kyiv-" + year + "-" + lang;
        write(new File(OUT, base + "-diffs.txt"), diffs);
        write(new File(OUT, base + "-observations.txt"), observations);
        System.out.println(base + ": expected " + expected.size() + ", app " + actual.size()
                + ", diffs " + diffs.size() + ", observations " + observations.size());

        assertTrue(diffs.isEmpty(), base + ": " + diffs.size() + " diffs, first: " + (diffs.isEmpty() ? "" : diffs.get(0)));
    }

    // ------------------------------------------------------------------------------------------ app rules

    /** GCalExport.exportEvent after GCalExpActivity.doExport added Caturmasya and masa begins/ends */
    static Event export(Day day, Day next, Names names, List<String> observations) {
        final List<String> festivals = new ArrayList<>(day.festivals);
        for (String key : day.caturmasya) // CaturmasyaUtils.addCaturmasya, default: Purnima system only
            if (!festivals.contains(key) && key.startsWith("purnima_")) festivals.add(key);
        if (day.masaStart) addOnce(festivals, day.masa + " begins"); // IMasaUtils.addNewMasaFestival
        else if (day.masaEnd) addOnce(festivals, day.masa + " ends");

        boolean ekadasi = false, parana = false, allDay = false;
        String title = null, start = day.sunrise, end = day.sunset;
        final boolean fasting = day.isFasting();

        if (fasting) {
            final String ekadasiName = null == day.fastingName ? null
                    : names.strings.getProperty("ekadasi." + day.fastingName.replace(' ', '_'));
            if (null != ekadasiName) { // IEkadasiUtils.getStringId != 0
                ekadasi = true;
                start = day.arunodaya;
                title = names.strings.getProperty("fastingFor") + ekadasiName + " " + names.strings.getProperty("Ekadasi");
            } else {
                final String fet = fastingEnd(day);
                if (null != fet) end = fet;
                else {
                    allDay = true;
                    if (null != day.fastingName && day.fastingName.startsWith("till noon"))
                        observations.add(day.date + " fast '" + day.fastingName
                                + "' exported as an all-day event (only exact 'till noon' gets the noon end)");
                }
            }
        } else if (null != day.paranaFrom || null != day.paranaAfter) {
            parana = true;
            title = names.strings.getProperty("expParanaTitle");
            if (null != day.paranaFrom) {
                start = day.paranaFrom;
                end = day.paranaTo;
            } else {
                start = day.paranaAfter; // and the end stays sunset
                observations.add(day.date + " parana 'after " + day.paranaAfter + "' exported till sunset " + end);
            }
        } else {
            end = day.noon;
        }

        if (!ekadasi && !fasting && !parana && festivals.isEmpty()) return null;

        if (null == title && !festivals.isEmpty()) {
            final String favorite = names.favorite(festivals);
            title = names.name(null != favorite ? favorite : festivals.get(0));
        }

        final List<String> desc = new ArrayList<>();
        if (parana) desc.add(names.strings.getProperty("expParanaDesc"));
        for (String f : festivals) desc.add(names.name(f));

        final LocalDateTime from = day.date.atTime(hm(start));
        LocalDateTime to;
        if (ekadasi) {
            if (null != next) {
                to = next.date.atTime(hm(null != next.paranaFrom ? next.paranaFrom : next.paranaAfter));
            } else {
                to = day.date.plusDays(1).atTime(hm(day.sunrise));
                observations.add(day.date + " Ekadasi on the last day of a month: the fast ends at "
                        + to.format(SHOW) + " (sunrise of the Ekadasi day + 1 day), not at the next day's parana");
            }
        } else {
            to = day.date.atTime(hm(end));
        }

        return new Event(day.date, ekadasi, title, String.join("\n", desc), allDay, from, to);
    }

    /** IGCalSupport.getFastingEndTime */
    static String fastingEnd(Day day) {
        if (null == day.fastingName) return null;
        switch (day.fastingName) {
            case "till noon":
                return day.noon;
            case "till dusk":
            case "till sunset":
                return day.sunset;
            case "till sunrise":
                return day.sunrise;
            case "till moonrise":
                return day.moonRise;
            case "till moonset":
                return day.moonSet;
            default:
                return null;
        }
    }

    static void addOnce(List<String> list, String value) {
        if (!list.contains(value)) list.add(value);
    }

    static LocalTime hm(String time) {
        return LocalTime.of(Integer.parseInt(time.substring(0, 2)), Integer.parseInt(time.substring(3, 5)));
    }

    // ------------------------------------------------------------------------------------------ GCal XML

    static final class Day {
        LocalDate date;
        String masa, sunrise, arunodaya, noon, sunset, moonRise, moonSet;
        String fast, fastingName, paranaFrom, paranaTo, paranaAfter;
        boolean masaStart, masaEnd;
        final List<String> festivals = new ArrayList<>();
        final List<String> caturmasya = new ArrayList<>();

        boolean isFasting() {
            return "*".equals(fast) || "".equals(fast);
        }
    }

    /** GCalXmlCalendar / GCalXmlDay of gaurabda-support */
    static List<Day> parse(String xml) throws Exception {
        final Document doc = DocumentBuilderFactory.newInstance().newDocumentBuilder()
                .parse(new ByteArrayInputStream(xml.getBytes(StandardCharsets.UTF_8)));
        final List<Day> days = new ArrayList<>();
        final NodeList masas = doc.getElementsByTagName("masa");

        for (int m = 0; m < masas.getLength(); m++) {
            final Element masa = (Element) masas.item(m);
            final NodeList dayNodes = masa.getElementsByTagName("day");
            for (int d = 0; d < dayNodes.getLength(); d++) {
                final Element e = (Element) dayNodes.item(d);
                final Day day = new Day();
                day.date = LocalDate.parse(e.getAttribute("date"), GCAL_DATE);
                day.masa = masa.getAttribute("name");
                day.masaStart = m == 1 && d == 0; // the 2nd <masa> of a month marks its 1st day
                day.sunrise = attr(e, "sunrise", "time");
                day.arunodaya = attr(e, "arunodaya", "time");
                day.noon = attr(e, "noon", "time");
                day.sunset = attr(e, "sunset", "time");
                day.moonRise = moon(attr(e, "moon", "rise"));
                day.moonSet = moon(attr(e, "moon", "set"));
                day.fast = attr(e, "fast", "mark");
                day.paranaFrom = attr(e, "parana", "from");
                day.paranaTo = attr(e, "parana", "to");
                day.paranaAfter = attr(e, "parana", "after");

                final NodeList fests = e.getElementsByTagName("festival");
                for (int f = 0; f < fests.getLength(); f++) {
                    final Element fe = (Element) fests.item(f);
                    String value = fe.getAttribute("name");
                    day.festivals.add(value);
                    if (!"-1".equals(fe.getAttribute("class"))) continue;
                    if (value.startsWith("Fasting for ")) value = value.substring(12);
                    else if (value.startsWith("(Fast ")) value = value.substring(6).replace(")", "");
                    if (null == day.fastingName) day.fastingName = value;
                    else if (value.contains("Ekadasi") && !day.fastingName.contains("Ekadasi"))
                        day.fastingName = value;
                }

                final NodeList cms = e.getElementsByTagName("caturmasya");
                for (int c = 0; c < cms.getLength(); c++) {
                    final Element ce = (Element) cms.item(c);
                    day.caturmasya.add(ce.getAttribute("system").toLowerCase(Locale.US) + "_caturmasya_"
                            + ce.getAttribute("day") + "_" + ce.getAttribute("month"));
                }
                days.add(day);
            }
        }

        for (int i = days.size() - 1; i > 0; i--) { // GCalXmlCalendar.endObject
            if (!days.get(i - 1).masa.equals(days.get(i).masa)) {
                days.get(i).masaStart = true;
                days.get(i - 1).masaEnd = true;
            }
        }
        return days;
    }

    static String attr(Element day, String tag, String name) {
        final NodeList list = day.getElementsByTagName(tag);
        if (0 == list.getLength()) return null;
        final Element e = (Element) list.item(0);
        return e.hasAttribute(name) ? e.getAttribute(name) : null;
    }

    static String moon(String time) {
        return null != time && time.length() >= 5 && Character.isDigit(time.charAt(0)) ? time : null;
    }

    // ------------------------------------------------------------------------------------------ the app

    static final class Event {
        final LocalDate date;
        final boolean ekadasi, allDay;
        final String title, desc;
        final LocalDateTime from, to;

        Event(LocalDate date, boolean ekadasi, String title, String desc, boolean allDay,
              LocalDateTime from, LocalDateTime to) {
            this.date = date;
            this.ekadasi = ekadasi;
            this.title = title;
            this.desc = desc;
            this.allDay = allDay;
            this.from = from;
            this.to = to;
        }

        /** all-day events: the calendar provider keeps them at UTC midnight, so only the date counts */
        String diff(Event app) {
            final List<String> d = new ArrayList<>();
            if (!eq(title, app.title)) d.add("title '" + title + "' <> app '" + app.title + "'");
            if (!eq(desc, app.desc)) d.add("desc [" + desc.replace("\n", " / ") + "] <> app ["
                    + (null == app.desc ? null : app.desc.replace("\n", " / ")) + "]");
            if (allDay != app.allDay) d.add("allDay " + allDay + " <> app " + app.allDay);
            if (allDay && app.allDay) {
                if (!from.toLocalDate().equals(app.from.toLocalDate()))
                    d.add("all-day date " + from.toLocalDate() + " <> app " + app.from.toLocalDate());
                return d.isEmpty() ? null : String.join("; ", d);
            }
            if (!from.equals(app.from)) d.add("start " + from.format(SHOW) + " <> app " + app.from.format(SHOW));
            if (!to.equals(app.to)) d.add("end " + to.format(SHOW) + " <> app " + app.to.format(SHOW));
            return d.isEmpty() ? null : String.join("; ", d);
        }

        @Override
        public String toString() {
            return from.format(SHOW) + ".." + to.format(SHOW) + (allDay ? " allDay" : "") + " '" + title + "' ["
                    + (null == desc ? "" : desc.replace("\n", " / ")) + "]";
        }
    }

    static boolean eq(String a, String b) {
        return null == a ? null == b : a.equals(b);
    }

    /** etc/ekadasi-app/Kyiv/*.tsv: dtstart, dtend (ms UTC), allDay, eventTimezone, title, description */
    static Map<LocalDate, Event> readApp(File file) throws IOException {
        final Map<LocalDate, Event> map = new TreeMap<>();
        for (String line : Files.readAllLines(file.toPath(), StandardCharsets.UTF_8)) {
            if (line.isEmpty() || line.startsWith("#")) continue;
            final String[] f = line.split("\t", -1);
            assertEquals(6, f.length, line);
            assertEquals("Europe/Kiev", f[3], line);
            final LocalDateTime from = local(Long.parseLong(f[0]));
            final LocalDateTime to = local(Long.parseLong(f[1]));
            final Event e = new Event(from.toLocalDate(), false, unesc(f[4]), unesc(f[5]), "1".equals(f[2]), from, to);
            final Event old = map.put(e.date, e);
            assertTrue(null == old, "two app events on " + e.date);
        }
        return map;
    }

    /** the app sets hours and minutes on a Calendar of "now": seconds and millis are noise */
    static LocalDateTime local(long ms) {
        return LocalDateTime.ofInstant(Instant.ofEpochMilli(ms), KYIV).withSecond(0).withNano(0);
    }

    static String unesc(String s) {
        final StringBuilder sb = new StringBuilder(s.length());
        for (int i = 0; i < s.length(); i++) {
            final char c = s.charAt(i);
            if (c == '\\' && i + 1 < s.length()) {
                final char n = s.charAt(++i);
                sb.append(n == 'n' ? '\n' : n == 't' ? '\t' : n);
            } else sb.append(c);
        }
        return sb.toString();
    }

    static final class Names {
        final List<String> ids, shown, main;
        final Set<Integer> icons = new HashSet<>();
        final Properties strings = new Properties();

        Names(String lang) throws IOException {
            ids = lines("all_events_ids.txt");
            shown = lines("event_names_" + lang + ".txt");
            main = lines("main_events_gcal_id.txt");
            for (String n : lines("event_icons.txt")) icons.add(Integer.parseInt(n));
            try (Reader r = new InputStreamReader(new FileInputStream(new File(APP, "strings_" + lang + ".properties")),
                    StandardCharsets.UTF_8)) {
                strings.load(r);
            }
        }

        /** MyGCalFestManager.getEventName */
        String name(String id) {
            final int n = ids.indexOf(id);
            if (-1 == n || n >= shown.size()) return id;
            final String name = shown.get(n);
            return name.length() > 1 ? name : id;
        }

        /** MyGCalFestManager.getFavorite: the first main festival with an icon (drawable eventN, N = line) */
        String favorite(List<String> festivals) {
            boolean any = false;
            for (String f : festivals) {
                if (!main.contains(f)) continue;
                any = true;
                if (icons.contains(ids.indexOf(f) + 1)) return f;
            }
            return any ? festivals.get(0) : null;
        }

        static List<String> lines(String name) throws IOException {
            return Files.readAllLines(new File(APP, name).toPath(), StandardCharsets.UTF_8);
        }
    }

    static void write(File file, List<String> lines) throws IOException {
        Files.write(file.toPath(), lines, StandardCharsets.UTF_8);
    }
}
