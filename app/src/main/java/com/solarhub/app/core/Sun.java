package com.solarhub.app.core;

import java.time.Instant;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/**
 * Sunrise and sunset (NOAA's simplified solar position formulas, good to a few minutes),
 * so the app knows when silent inverters are simply asleep.
 */
public final class Sun {
    /** Angeles City, Pampanga. */
    public static final double LAT = 15.145, LON = 120.588;

    private Sun() { }

    /** Sunrise and sunset for a day, as minutes after local midnight; null near the poles. */
    public static double[] riseSet(LocalDate date, double lat, double lon, ZoneId zone) {
        double gamma = 2 * Math.PI / 365.0 * (date.getDayOfYear() - 1);
        double eqTime = 229.18 * (0.000075 + 0.001868 * Math.cos(gamma) - 0.032077 * Math.sin(gamma)
                - 0.014615 * Math.cos(2 * gamma) - 0.040849 * Math.sin(2 * gamma));
        double decl = 0.006918 - 0.399912 * Math.cos(gamma) + 0.070257 * Math.sin(gamma)
                - 0.006758 * Math.cos(2 * gamma) + 0.000907 * Math.sin(2 * gamma)
                - 0.002697 * Math.cos(3 * gamma) + 0.00148 * Math.sin(3 * gamma);
        double latR = Math.toRadians(lat);
        double cosHa = Math.cos(Math.toRadians(90.833)) / (Math.cos(latR) * Math.cos(decl)) - Math.tan(latR) * Math.tan(decl);
        if (cosHa < -1 || cosHa > 1) return null;
        double ha = Math.toDegrees(Math.acos(cosHa));
        double riseUtc = 720 - 4 * (lon + ha) - eqTime;
        double setUtc = 720 - 4 * (lon - ha) - eqTime;
        int offsetMin = zone.getRules().getOffset(date.atStartOfDay(zone).toInstant()).getTotalSeconds() / 60;
        return new double[] { riseUtc + offsetMin, setUtc + offsetMin };
    }

    private static double minuteOfDay(long nowMs, ZoneId zone) {
        LocalDateTime t = LocalDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone);
        return t.getHour() * 60 + t.getMinute() + t.getSecond() / 60.0;
    }

    /** True between sunset and sunrise. */
    public static boolean isNight(long nowMs) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).toLocalDate();
        double[] rs = riseSet(day, LAT, LON, zone);
        if (rs == null) return false;
        double m = minuteOfDay(nowMs, zone);
        return m < rs[0] || m > rs[1];
    }

    /**
     * Start of the current night-time pause for SolisCloud (45 minutes after sunset), or -1
     * when it is daytime. Before sunrise, the pause began after the previous evening's sunset.
     */
    public static long pauseStartMs(long nowMs) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).toLocalDate();
        double[] rs = riseSet(day, LAT, LON, zone);
        if (rs == null) return -1;
        double m = minuteOfDay(nowMs, zone);
        if (m >= rs[1] + 45) return atMinute(day, rs[1] + 45, zone);
        if (m < rs[0]) {
            LocalDate y = day.minusDays(1);
            double[] ry = riseSet(y, LAT, LON, zone);
            return ry == null ? -1 : atMinute(y, ry[1] + 45, zone);
        }
        return -1;
    }

    private static long atMinute(LocalDate day, double minute, ZoneId zone) {
        return day.atStartOfDay(zone).toInstant().toEpochMilli() + Math.round(minute * 60_000.0);
    }

    /**
     * True when the sun has been up long enough for inverters to be working
     * (from 45 minutes after sunrise to 45 minutes before sunset).
     */
    public static boolean productiveHours(long nowMs) {
        ZoneId zone = ZoneId.systemDefault();
        LocalDate day = ZonedDateTime.ofInstant(Instant.ofEpochMilli(nowMs), zone).toLocalDate();
        double[] rs = riseSet(day, LAT, LON, zone);
        if (rs == null) return true;
        double m = minuteOfDay(nowMs, zone);
        return m >= rs[0] + 45 && m <= rs[1] - 45;
    }
}
