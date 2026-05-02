package com.zitopup.models;

import com.google.gson.Gson;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Stores cumulative top-up data for a player.
 * daily/weekly/monthly fields are reset on schedule.
 */
public class PlayerTopupData {

    private static final Gson GSON = new Gson();
    private static final Type LIST_TYPE = new TypeToken<List<String>>() {}.getType();

    private UUID   playerUUID;
    private String playerName;

    /** Cumulative real-money amounts (VND) for each period */
    private long   totalTopup;
    private long   dailyTopup;
    private long   weeklyTopup;
    private long   monthlyTopup;

    /** Timestamp of last successful topup */
    private long   lastTopup;

    /** JSON array of milestone IDs that have already been claimed */
    private List<String> milestonesClaimed = new ArrayList<>();

    public PlayerTopupData() {}

    public PlayerTopupData(UUID uuid, String name) {
        this.playerUUID = uuid;
        this.playerName = name;
    }

    // ---- Getters / Setters ----

    public UUID   getPlayerUUID()                { return playerUUID; }
    public void   setPlayerUUID(UUID uuid)        { this.playerUUID = uuid; }

    public String getPlayerName()                { return playerName; }
    public void   setPlayerName(String name)     { this.playerName = name; }

    public long   getTotalTopup()                { return totalTopup; }
    public void   setTotalTopup(long v)          { this.totalTopup = v; }

    public long   getDailyTopup()                { return dailyTopup; }
    public void   setDailyTopup(long v)          { this.dailyTopup = v; }

    public long   getWeeklyTopup()               { return weeklyTopup; }
    public void   setWeeklyTopup(long v)         { this.weeklyTopup = v; }

    public long   getMonthlyTopup()              { return monthlyTopup; }
    public void   setMonthlyTopup(long v)        { this.monthlyTopup = v; }

    public long   getLastTopup()                 { return lastTopup; }
    public void   setLastTopup(long v)           { this.lastTopup = v; }

    public List<String> getMilestonesClaimed()   { return milestonesClaimed; }
    public void setMilestonesClaimed(List<String> list) {
        this.milestonesClaimed = list != null ? list : new ArrayList<>();
    }

    // ---- JSON serialization helpers for SQL storage ----

    public String getMilestonesClaimedJson() {
        return GSON.toJson(milestonesClaimed);
    }

    public void setMilestonesClaimedJson(String json) {
        if (json == null || json.isEmpty()) {
            this.milestonesClaimed = new ArrayList<>();
            return;
        }
        try {
            List<String> parsed = GSON.fromJson(json, LIST_TYPE);
            this.milestonesClaimed = parsed != null ? parsed : new ArrayList<>();
        } catch (Exception e) {
            this.milestonesClaimed = new ArrayList<>();
        }
    }

    // ---- Convenience ----

    public void addMilestoneClaimed(String milestoneId) {
        if (!milestonesClaimed.contains(milestoneId)) {
            milestonesClaimed.add(milestoneId);
        }
    }

    public boolean hasClaimed(String milestoneId) {
        return milestonesClaimed.contains(milestoneId);
    }

    /** Remove all milestone IDs in the given list from claimed set. */
    public boolean removeMilestoneClaims(List<String> ids) {
        return milestonesClaimed.removeAll(ids);
    }

    /**
     * Add payment amount to all tracking periods.
     * @param paymentAmount VND paid
     */
    public void addTopup(long paymentAmount) {
        this.totalTopup   += paymentAmount;
        this.dailyTopup   += paymentAmount;
        this.weeklyTopup  += paymentAmount;
        this.monthlyTopup += paymentAmount;
        this.lastTopup     = System.currentTimeMillis();
    }
}
