package com.zitopup.models;

import java.util.UUID;

/**
 * Represents a single top-up transaction.
 */
public class Transaction {

    public static final String STATUS_PENDING   = "pending";
    public static final String STATUS_COMPLETED = "completed";
    public static final String STATUS_FAILED    = "failed";

    private String  id;
    private UUID    playerUUID;
    private String  playerName;
    private String  packageId;

    /** Base coins/currency amount from the package (before bonus) */
    private long    amount;
    /** Bonus coins/currency added (from promo or package bonus) */
    private long    bonusAmount;
    /** amount + bonusAmount */
    private long    totalAmount;

    /** Real-money price paid (VND) */
    private double  paymentAmount;
    /** e.g. momo, zalopay, bank */
    private String  paymentMethod;
    /** Unique transfer content shown to player (e.g. DH123456) */
    private String  paymentContent;

    private String  status;
    private long    createdAt;
    private long    completedAt;
    /** External payment gateway reference */
    private String  externalId;

    public Transaction() {}

    // ---- Getters / Setters ----

    public String getId()                        { return id; }
    public void   setId(String id)               { this.id = id; }

    public UUID   getPlayerUUID()                { return playerUUID; }
    public void   setPlayerUUID(UUID playerUUID) { this.playerUUID = playerUUID; }

    public String getPlayerName()                { return playerName; }
    public void   setPlayerName(String name)     { this.playerName = name; }

    public String getPackageId()                 { return packageId; }
    public void   setPackageId(String packageId) { this.packageId = packageId; }

    public long   getAmount()                    { return amount; }
    public void   setAmount(long amount)         { this.amount = amount; }

    public long   getBonusAmount()               { return bonusAmount; }
    public void   setBonusAmount(long bonus)     { this.bonusAmount = bonus; }

    public long   getTotalAmount()               { return totalAmount; }
    public void   setTotalAmount(long total)     { this.totalAmount = total; }

    public double getPaymentAmount()             { return paymentAmount; }
    public void   setPaymentAmount(double pa)    { this.paymentAmount = pa; }

    public String getPaymentMethod()             { return paymentMethod; }
    public void   setPaymentMethod(String m)     { this.paymentMethod = m; }

    public String getPaymentContent()            { return paymentContent; }
    public void   setPaymentContent(String v)    { this.paymentContent = v; }

    public String getStatus()                    { return status; }
    public void   setStatus(String status)       { this.status = status; }

    public long   getCreatedAt()                 { return createdAt; }
    public void   setCreatedAt(long t)           { this.createdAt = t; }

    public long   getCompletedAt()               { return completedAt; }
    public void   setCompletedAt(long t)         { this.completedAt = t; }

    public String getExternalId()                { return externalId; }
    public void   setExternalId(String eid)      { this.externalId = eid; }
}
