package com.zitopup.models;

/**
 * A promotional schedule that applies an extra bonus % during a time window.
 * Supports one-shot and recurring (daily / weekly / monthly) modes.
 */
public class PromoSchedule {

    private String  id;
    private String  displayName;
    private boolean enabled;

    /** none | daily | weekly | monthly */
    private String  recurring = "none";

    // One-shot epoch ms (used when recurring = "none")
    private long    startEpoch;
    private long    endEpoch;

    // Recurring fields
    private int     startHour;
    private int     startMinute;
    private int     endHour;
    private int     endMinute;
    /** For weekly: e.g. "MONDAY". For monthly: day number as string e.g. "1". */
    private String  startDay;

    private int     bonusPercent;
    private boolean showBossBar;
    private String  bossBarText;

    public PromoSchedule() {}

    // ---- Getters / Setters ----

    public String  getId()                          { return id; }
    public void    setId(String id)                 { this.id = id; }

    public String  getDisplayName()                 { return displayName; }
    public void    setDisplayName(String n)         { this.displayName = n; }

    public boolean isEnabled()                      { return enabled; }
    public void    setEnabled(boolean e)            { this.enabled = e; }

    public String  getRecurring()                   { return recurring; }
    public void    setRecurring(String r)           { this.recurring = r != null ? r : "none"; }

    public long    getStartEpoch()                  { return startEpoch; }
    public void    setStartEpoch(long t)            { this.startEpoch = t; }

    public long    getEndEpoch()                    { return endEpoch; }
    public void    setEndEpoch(long t)              { this.endEpoch = t; }

    public int     getStartHour()                   { return startHour; }
    public void    setStartHour(int h)              { this.startHour = h; }

    public int     getStartMinute()                 { return startMinute; }
    public void    setStartMinute(int m)            { this.startMinute = m; }

    public int     getEndHour()                     { return endHour; }
    public void    setEndHour(int h)                { this.endHour = h; }

    public int     getEndMinute()                   { return endMinute; }
    public void    setEndMinute(int m)              { this.endMinute = m; }

    public String  getStartDay()                    { return startDay; }
    public void    setStartDay(String d)            { this.startDay = d; }

    public int     getBonusPercent()                { return bonusPercent; }
    public void    setBonusPercent(int p)           { this.bonusPercent = p; }

    public boolean isShowBossBar()                  { return showBossBar; }
    public void    setShowBossBar(boolean b)        { this.showBossBar = b; }

    public String  getBossBarText()                 { return bossBarText; }
    public void    setBossBarText(String t)         { this.bossBarText = t; }

    /**
     * Returns true if this promo is currently active (based on system time).
     */
    public boolean isActiveNow() {
        if (!enabled) return false;
        long now = System.currentTimeMillis();

        return switch (recurring.toLowerCase()) {
            case "none" -> now >= startEpoch && now <= endEpoch;
            case "daily" -> {
                java.util.Calendar cal = java.util.Calendar.getInstance();
                int hour   = cal.get(java.util.Calendar.HOUR_OF_DAY);
                int minute = cal.get(java.util.Calendar.MINUTE);
                int nowMin = hour * 60 + minute;
                int sMin   = startHour * 60 + startMinute;
                int eMin   = endHour   * 60 + endMinute;
                yield nowMin >= sMin && nowMin <= eMin;
            }
            case "weekly" -> {
                java.util.Calendar cal = java.util.Calendar.getInstance();
                int dow = cal.get(java.util.Calendar.DAY_OF_WEEK); // 1=Sun
                int hour   = cal.get(java.util.Calendar.HOUR_OF_DAY);
                int minute = cal.get(java.util.Calendar.MINUTE);
                int targetDow = dayOfWeekIndex(startDay);
                if (targetDow < 0) yield false;
                if (dow != targetDow) yield false;
                int nowMin = hour * 60 + minute;
                int sMin   = startHour * 60 + startMinute;
                int eMin   = endHour   * 60 + endMinute;
                yield nowMin >= sMin && nowMin <= eMin;
            }
            case "monthly" -> {
                java.util.Calendar cal = java.util.Calendar.getInstance();
                int dom  = cal.get(java.util.Calendar.DAY_OF_MONTH);
                int targetDom = parseIntSafe(startDay, -1);
                if (targetDom < 0 || dom != targetDom) yield false;
                int hour   = cal.get(java.util.Calendar.HOUR_OF_DAY);
                int minute = cal.get(java.util.Calendar.MINUTE);
                int nowMin = hour * 60 + minute;
                int sMin   = startHour * 60 + startMinute;
                int eMin   = endHour   * 60 + endMinute;
                yield nowMin >= sMin && nowMin <= eMin;
            }
            default -> false;
        };
    }

    /**
     * Remaining milliseconds until promo ends (approximate for recurring).
     */
    public long remainingMs() {
        long now = System.currentTimeMillis();
        if (recurring.equalsIgnoreCase("none")) {
            return Math.max(0, endEpoch - now);
        }
        // Recurring: calculate within current period
        java.util.Calendar cal = java.util.Calendar.getInstance();
        java.util.Calendar end = (java.util.Calendar) cal.clone();
        end.set(java.util.Calendar.HOUR_OF_DAY, endHour);
        end.set(java.util.Calendar.MINUTE, endMinute);
        end.set(java.util.Calendar.SECOND, 0);
        end.set(java.util.Calendar.MILLISECOND, 0);
        return Math.max(0, end.getTimeInMillis() - now);
    }

    /** Returns formatted remaining time string: "Xh Ym Zs" */
    public String remainingFormatted() {
        long ms      = remainingMs();
        long secs    = ms / 1000;
        long hours   = secs / 3600;
        long minutes = (secs % 3600) / 60;
        long seconds = secs % 60;
        if (hours > 0) return hours + "h " + minutes + "m";
        if (minutes > 0) return minutes + "m " + seconds + "s";
        return seconds + "s";
    }

    // ---- helpers ----
    private static int dayOfWeekIndex(String day) {
        if (day == null) return -1;
        return switch (day.toUpperCase()) {
            case "SUNDAY"    -> java.util.Calendar.SUNDAY;
            case "MONDAY"    -> java.util.Calendar.MONDAY;
            case "TUESDAY"   -> java.util.Calendar.TUESDAY;
            case "WEDNESDAY" -> java.util.Calendar.WEDNESDAY;
            case "THURSDAY"  -> java.util.Calendar.THURSDAY;
            case "FRIDAY"    -> java.util.Calendar.FRIDAY;
            case "SATURDAY"  -> java.util.Calendar.SATURDAY;
            default -> -1;
        };
    }

    private static int parseIntSafe(String s, int fallback) {
        try { return Integer.parseInt(s); } catch (Exception e) { return fallback; }
    }
}
