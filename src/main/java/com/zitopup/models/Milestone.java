package com.zitopup.models;

import java.util.ArrayList;
import java.util.List;

/**
 * A reward milestone (weekly / monthly / alltime).
 */

public class Milestone {

    private String  id;
    private String  displayName;
    /** weekly | monthly | alltime */
    private String  type;
    /** VND threshold to unlock this milestone */
    private long    threshold;
    private List<String> commands = new ArrayList<>();
    /** If true, resets with the period (weekly/monthly) so it can be reearned */
    private boolean repeatable;

    // Thêm note mô tả quà tặng
    private List<String> note = new ArrayList<>();
    public List<String> getNote() { return note; }
    public void setNote(List<String> note) { this.note = note != null ? note : new ArrayList<>(); }

    public Milestone() {}

    public String  getId()                          { return id; }
    public void    setId(String id)                 { this.id = id; }

    public String  getDisplayName()                 { return displayName; }
    public void    setDisplayName(String n)         { this.displayName = n; }

    public String  getType()                        { return type; }
    public void    setType(String t)                { this.type = t; }

    public long    getThreshold()                   { return threshold; }
    public void    setThreshold(long t)             { this.threshold = t; }

    public List<String> getCommands()               { return commands; }
    public void    setCommands(List<String> c)      { this.commands = c != null ? c : new ArrayList<>(); }

    public boolean isRepeatable()                   { return repeatable; }
    public void    setRepeatable(boolean r)         { this.repeatable = r; }
}
