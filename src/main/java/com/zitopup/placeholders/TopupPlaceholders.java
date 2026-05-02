package com.zitopup.placeholders;

import com.zitopup.ZiTopup;
import com.zitopup.managers.FlyTimeManager;
import com.zitopup.managers.RankExpiryManager;
import com.zitopup.managers.ServerMilestoneManager;
import com.zitopup.models.Milestone;
import com.zitopup.models.PlayerTopupData;
import com.zitopup.models.PromoSchedule;
import me.clip.placeholderapi.expansion.PlaceholderExpansion;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.text.DecimalFormat;
import java.text.SimpleDateFormat;
import java.util.*;

/**
 * PlaceholderAPI expansion for ZiTopup.
 *
 * <h3>Personal stats</h3>
 * <pre>
 *   %zitopup_total%                     – all-time topup (VND)
 *   %zitopup_weekly%                    – weekly topup
 *   %zitopup_monthly%                   – monthly topup
 *   %zitopup_daily%                     – daily topup
 *   %zitopup_last_topup%                – date of last topup (dd/MM/yyyy HH:mm)
 * </pre>
 *
 * <h3>Leaderboard position</h3>
 * <pre>
 *   %zitopup_rank_total%                – position in all-time leaderboard
 *   %zitopup_rank_weekly%
 *   %zitopup_rank_monthly%
 *   %zitopup_rank_daily%
 * </pre>
 *
 * <h3>Top leaderboard</h3>
 * <pre>
 *   %zitopup_top_total_&lt;n&gt;%             – nth player name
 *   %zitopup_top_total_amount_&lt;n&gt;%      – nth player amount
 *   %zitopup_top_weekly_&lt;n&gt;%
 *   %zitopup_top_weekly_amount_&lt;n&gt;%
 *   %zitopup_top_monthly_&lt;n&gt;%
 *   %zitopup_top_monthly_amount_&lt;n&gt;%
 *   %zitopup_top_daily_&lt;n&gt;%
 *   %zitopup_top_daily_amount_&lt;n&gt;%
 * </pre>
 *
 * <h3>Fly time</h3>
 * <pre>
 *   %zitopup_fly_remaining%             – formatted remaining (e.g. 2h30m)
 *   %zitopup_fly_remaining_short%       – top 2 units for scoreboard (e.g. 2h 30m)
 *   %zitopup_fly_seconds%               – raw remaining seconds
 *   %zitopup_fly_active%                – true/false
 * </pre>
 *
 * <h3>Rank (LuckPerms track)</h3>
 * <pre>
 *   %zitopup_lp_rank%                   – current rank name in configured track
 *   %zitopup_lp_rank_expiry%            – formatted remaining (e.g. 15d 3h)
 *   %zitopup_lp_rank_expiry_short%      – top 2 units for scoreboard (e.g. 15d 3h)
 *   %zitopup_lp_rank_expiry_date%       – expiry date dd/MM/yyyy HH:mm
 *   %zitopup_lp_rank_permanent%         – true/false
 *   %zitopup_lp_rank_expired%           – true/false
 *   %zitopup_lp_rank_autorenew%         – true/false
 * </pre>
 *
 * <h3>Coin balance</h3>
 * <pre>
 *   %zitopup_coin_balance%              – current balance from configured economy
 *   %zitopup_coin_system%               – economy system name
 * </pre>
 *
 * <h3>Personal milestones</h3>
 * <pre>
 *   %zitopup_milestone_claimed%         – count claimed
 *   %zitopup_milestone_total%           – total milestones
 *   %zitopup_milestone_progress%        – "3/10"
 *   %zitopup_milestone_next_name%       – next unclaimed milestone name
 *   %zitopup_milestone_next_threshold%  – its threshold
 *   %zitopup_milestone_next_remaining%  – amount still needed
 * </pre>
 *
 * <h3>Server milestones</h3>
 * <pre>
 *   %zitopup_server_total%              – server monthly total
 *   %zitopup_server_milestone_claimed%  – count claimed
 *   %zitopup_server_milestone_total%    – total server milestones
 *   %zitopup_server_milestone_next_name%      – next unclaimed name
 *   %zitopup_server_milestone_next_threshold% – its threshold
 *   %zitopup_server_milestone_next_remaining% – amount remaining
 * </pre>
 *
 * <h3>Promo</h3>
 * <pre>
 *   %zitopup_active_promo_name%         – active promo display name
 *   %zitopup_active_promo_bonus%        – bonus %
 *   %zitopup_active_promo_time%         – remaining time
 * </pre>
 */
public class TopupPlaceholders extends PlaceholderExpansion {

    private final ZiTopup plugin;
    private final DecimalFormat numFmt;

    public TopupPlaceholders(ZiTopup plugin) {
        this.plugin = plugin;
        String pattern = plugin.getConfig().getString("format.number-format", "#,###");
        numFmt = new DecimalFormat(pattern);
    }

    @Override
    public @NotNull String getIdentifier() { return "zitopup"; }

    @Override
    public @NotNull String getAuthor()     { return "ZiBot"; }

    @Override
    public @NotNull String getVersion()    { return plugin.getDescription().getVersion(); }

    @Override
    public boolean persist()               { return true; }

    @Override
    public @Nullable String onRequest(OfflinePlayer player, @NotNull String params) {
        params = params.toLowerCase();

        // ── Personal stats ─────────────────────────────────────────────
        if (params.equals("total") || params.equals("alltime")) {
            return numFmt.format(getDataOrEmpty(player).getTotalTopup());
        }
        if (params.equals("weekly")) {
            return numFmt.format(getDataOrEmpty(player).getWeeklyTopup());
        }
        if (params.equals("monthly")) {
            return numFmt.format(getDataOrEmpty(player).getMonthlyTopup());
        }
        if (params.equals("daily")) {
            return numFmt.format(getDataOrEmpty(player).getDailyTopup());
        }
        if (params.equals("last_topup")) {
            long ts = getDataOrEmpty(player).getLastTopup();
            if (ts <= 0) return "N/A";
            return new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(ts));
        }

        // ── Top leaderboard ────────────────────────────────────────────
        if (params.startsWith("top_")) {
            return resolveTop(params.substring(4));
        }

        // ── Leaderboard position ───────────────────────────────────────
        if (params.startsWith("rank_")) {
            String period = params.substring(5);
            if (player == null) return "0";
            return String.valueOf(getRank(player, period));
        }

        // ── Fly time ──────────────────────────────────────────────────
        if (params.equals("fly_remaining")) {
            if (player == null) return "0s";
            long secs = plugin.getFlyTimeManager().getRemainingSeconds(player.getUniqueId());
            String fmt = plugin.getConfig().getString("format.fly-remaining-format", "{d}d {h}h {m}m {s}s");
            return applyTimeFormat(fmt, secs);
        }
        if (params.equals("fly_remaining_short")) {
            if (player == null) return "00s";
            long secs = plugin.getFlyTimeManager().getRemainingSeconds(player.getUniqueId());
            return shortTimeFormat(secs);
        }
        if (params.equals("fly_seconds")) {
            if (player == null) return "0";
            return String.valueOf(plugin.getFlyTimeManager().getRemainingSeconds(player.getUniqueId()));
        }
        if (params.equals("fly_active")) {
            if (player == null) return "false";
            return String.valueOf(plugin.getFlyTimeManager().hasFlyTime(player.getUniqueId()));
        }

        // ── LP Rank info ──────────────────────────────────────────────
        if (params.equals("lp_rank")) {
            if (player == null) return "";
            return resolveLpRankName(player.getUniqueId());
        }
        if (params.equals("lp_rank_expiry")) {
            if (player == null) return "N/A";
            return resolveLpRankExpiry(player.getUniqueId());
        }
        if (params.equals("lp_rank_expiry_short")) {
            if (player == null) return "N/A";
            return resolveLpRankExpiryShort(player.getUniqueId());
        }
        if (params.equals("lp_rank_expiry_date")) {
            if (player == null) return "N/A";
            return resolveLpRankExpiryDate(player.getUniqueId());
        }
        if (params.equals("lp_rank_permanent")) {
            if (player == null) return "false";
            RankExpiryManager.RankExpiry re = plugin.getRankExpiryManager().getExpiry(player.getUniqueId());
            return String.valueOf(re != null && re.isPermanent());
        }
        if (params.equals("lp_rank_expired")) {
            if (player == null) return "false";
            return String.valueOf(plugin.getRankExpiryManager().isExpired(player.getUniqueId()));
        }
        if (params.equals("lp_rank_autorenew")) {
            if (player == null) return "false";
            return String.valueOf(plugin.getRankExpiryManager().isAutoRenewEnabled(player.getUniqueId()));
        }

        // ── Coin balance ──────────────────────────────────────────────
        if (params.equals("coin_balance")) {
            if (player == null) return "0";
            Player online = player.isOnline() ? player.getPlayer() : null;
            long bal = plugin.getTopupManager().getPlayerCoinBalance(player.getUniqueId(), online);
            return numFmt.format(bal);
        }
        if (params.equals("coin_system")) {
            return plugin.getConfig().getString("shop.coin-system", "vault");
        }

        // ── Personal milestones ───────────────────────────────────────
        if (params.equals("milestone_claimed")) {
            return String.valueOf(getDataOrEmpty(player).getMilestonesClaimed().size());
        }
        if (params.equals("milestone_total")) {
            return String.valueOf(plugin.getRewardManager().getAllMilestones().size());
        }
        if (params.equals("milestone_progress")) {
            int claimed = getDataOrEmpty(player).getMilestonesClaimed().size();
            int total = plugin.getRewardManager().getAllMilestones().size();
            return claimed + "/" + total;
        }
        if (params.equals("milestone_next_name")) {
            Milestone next = findNextMilestone(player);
            return next != null ? stripColor(next.getDisplayName()) : "N/A";
        }
        if (params.equals("milestone_next_threshold")) {
            Milestone next = findNextMilestone(player);
            return next != null ? numFmt.format(next.getThreshold()) : "0";
        }
        if (params.equals("milestone_next_remaining")) {
            return resolveNextMilestoneRemaining(player);
        }

        // ── Server milestones ─────────────────────────────────────────
        if (params.equals("server_total")) {
            return numFmt.format(plugin.getDatabaseManager().getServerMonthlyTotal());
        }
        if (params.equals("server_milestone_claimed")) {
            return String.valueOf(plugin.getServerMilestoneManager().getClaimedCount());
        }
        if (params.equals("server_milestone_total")) {
            return String.valueOf(plugin.getServerMilestoneManager().getMilestoneCount());
        }
        if (params.equals("server_milestone_next_name")) {
            ServerMilestoneManager.ServerMilestone sm = plugin.getServerMilestoneManager().getNextUnclaimed();
            return sm != null ? stripColor(sm.getDisplayName()) : "N/A";
        }
        if (params.equals("server_milestone_next_threshold")) {
            ServerMilestoneManager.ServerMilestone sm = plugin.getServerMilestoneManager().getNextUnclaimed();
            return sm != null ? numFmt.format(sm.getThreshold()) : "0";
        }
        if (params.equals("server_milestone_next_remaining")) {
            ServerMilestoneManager.ServerMilestone sm = plugin.getServerMilestoneManager().getNextUnclaimed();
            if (sm == null) return "0";
            long serverTotal = plugin.getDatabaseManager().getServerMonthlyTotal();
            long remaining = Math.max(0, sm.getThreshold() - serverTotal);
            return numFmt.format(remaining);
        }

        // ── Promo info ────────────────────────────────────────────────
        if (params.equals("active_promo_name")) {
            return getActivePromoField("name");
        }
        if (params.equals("active_promo_bonus")) {
            return getActivePromoField("bonus");
        }
        if (params.equals("active_promo_time")) {
            return getActivePromoField("time");
        }

        return null;
    }

    // ------------------------------------------------------------------
    // Helpers
    // ------------------------------------------------------------------

    private PlayerTopupData getDataOrEmpty(OfflinePlayer player) {
        if (player == null) return new PlayerTopupData();
        PlayerTopupData d = plugin.getDatabaseManager().getPlayerData(player.getUniqueId());
        return d != null ? d : new PlayerTopupData();
    }

    private String resolveTop(String sub) {
        boolean amount = sub.contains("_amount_");
        String period;
        int rank;
        try {
            if (amount) {
                String[] parts = sub.split("_amount_", 2);
                period = parts[0];
                rank   = Integer.parseInt(parts[1]);
            } else {
                int lastUnderscore = sub.lastIndexOf('_');
                period = sub.substring(0, lastUnderscore);
                rank   = Integer.parseInt(sub.substring(lastUnderscore + 1));
            }
        } catch (Exception e) {
            return "";
        }

        int limit = plugin.getConfig().getInt("top-limit", 10);
        List<PlayerTopupData> top = plugin.getDatabaseManager().getTopPlayers(period, Math.max(rank, limit));
        if (rank < 1 || rank > top.size()) return amount ? "0" : "N/A";

        PlayerTopupData entry = top.get(rank - 1);
        if (amount) {
            long val = switch (period) {
                case "daily"   -> entry.getDailyTopup();
                case "weekly"  -> entry.getWeeklyTopup();
                case "monthly" -> entry.getMonthlyTopup();
                default        -> entry.getTotalTopup();
            };
            return numFmt.format(val);
        }
        return entry.getPlayerName();
    }

    private int getRank(OfflinePlayer player, String period) {
        List<PlayerTopupData> top = plugin.getDatabaseManager().getTopPlayers(period, Integer.MAX_VALUE);
        for (int i = 0; i < top.size(); i++) {
            if (top.get(i).getPlayerUUID().equals(player.getUniqueId())) return i + 1;
        }
        return 0;
    }

    // ── LP rank helpers ───────────────────────────────────────────────

    private String resolveLpRankName(UUID uuid) {
        if (!plugin.getLuckPermsHook().isAvailable()) return "";
        String track = plugin.getConfig().getString("luckperms.track", "rank");
        String rank = plugin.getLuckPermsHook().getCurrentRankInTrack(uuid, track);
        return rank != null ? rank : plugin.getConfig().getString("luckperms.default-group", "default");
    }

    private String resolveLpRankExpiry(UUID uuid) {
        RankExpiryManager.RankExpiry re = plugin.getRankExpiryManager().getExpiry(uuid);
        if (re == null) return "N/A";
        if (re.isPermanent()) return "Vĩnh viễn";
        if (re.isExpired()) return "Hết hạn";
        String fmt = plugin.getConfig().getString("format.rank-expiry-format", "{d}d {h}h {m}m {s}s");
        return applyTimeFormat(fmt, re.remainingMs() / 1000);
    }

    private String resolveLpRankExpiryShort(UUID uuid) {
        RankExpiryManager.RankExpiry re = plugin.getRankExpiryManager().getExpiry(uuid);
        if (re == null) return "N/A";
        if (re.isPermanent()) return "Vĩnh viễn";
        if (re.isExpired()) return "Hết hạn";
        return shortTimeFormat(re.remainingMs() / 1000);
    }

    private String resolveLpRankExpiryDate(UUID uuid) {
        RankExpiryManager.RankExpiry re = plugin.getRankExpiryManager().getExpiry(uuid);
        if (re == null) return "N/A";
        if (re.isPermanent()) return "Vĩnh viễn";
        return new SimpleDateFormat("dd/MM/yyyy HH:mm").format(new Date(re.expiresMs()));
    }

    // ── Personal milestone helpers ────────────────────────────────────

    private Milestone findNextMilestone(OfflinePlayer player) {
        PlayerTopupData data = getDataOrEmpty(player);
        List<Milestone> all = plugin.getRewardManager().getAllMilestones();
        for (Milestone m : all) {
            if (!data.hasClaimed(m.getId())) return m;
        }
        return null;
    }

    private String resolveNextMilestoneRemaining(OfflinePlayer player) {
        Milestone next = findNextMilestone(player);
        if (next == null) return "0";
        PlayerTopupData data = getDataOrEmpty(player);
        long current = switch (next.getType()) {
            case "daily"   -> data.getDailyTopup();
            case "weekly"  -> data.getWeeklyTopup();
            case "monthly" -> data.getMonthlyTopup();
            default        -> data.getTotalTopup();
        };
        return numFmt.format(Math.max(0, next.getThreshold() - current));
    }

    // ── Promo helpers ─────────────────────────────────────────────────

    private String getActivePromoField(String field) {
        Collection<PromoSchedule> promos = plugin.getPromoManager().getAllPromos();
        for (PromoSchedule p : promos) {
            if (p.isActiveNow()) {
                return switch (field) {
                    case "name"  -> stripColor(p.getDisplayName());
                    case "bonus" -> String.valueOf(p.getBonusPercent());
                    case "time"  -> p.remainingFormatted();
                    default      -> "";
                };
            }
        }
        return switch (field) {
            case "bonus" -> "0";
            case "time"  -> "0s";
            default      -> "Không có";
        };
    }

    // ── Format helpers ────────────────────────────────────────────────

    /**
     * Short time format: shows only the top 2 non-zero units.
     * <ul>
     *   <li>3d 5h 30m 10s → {@code 3d 5h}</li>
     *   <li>0d 2h 15m 0s  → {@code 2h 15m}</li>
     *   <li>0d 0h 8m 30s  → {@code 8m 30s}</li>
     *   <li>0d 0h 0m 45s  → {@code 45s}</li>
     *   <li>0                → {@code 00s}</li>
     * </ul>
     */
    private static String shortTimeFormat(long totalSeconds) {
        if (totalSeconds <= 0) return "00s";
        long d = totalSeconds / 86400;
        long h = (totalSeconds % 86400) / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;

        // Collect non-zero units with their labels
        StringBuilder sb = new StringBuilder();
        int count = 0;
        if (d > 0 && count < 2) { sb.append(d).append("d "); count++; }
        if (h > 0 && count < 2) { sb.append(h).append("h "); count++; }
        if (m > 0 && count < 2) { sb.append(m).append("m "); count++; }
        if (s > 0 && count < 2) { sb.append(s).append("s "); count++; }

        String result = sb.toString().trim();
        return result.isEmpty() ? "00s" : result;
    }

    /**
     * Format a duration (in seconds) using a configurable pattern.
     *
     * <p>Pattern tokens: {@code {d}} = days, {@code {h}} = hours,
     * {@code {m}} = minutes, {@code {s}} = seconds.
     * Any token with a zero value — together with its surrounding text up to
     * the next token — is automatically removed from the output.
     *
     * <p>Example: {@code "{d}d {h}h {m}m {s}s"} with 5430 seconds
     * (= 1h30m30s) → {@code "1h 30m 30s"} (the leading "0d" segment is dropped).
     */
    private static String applyTimeFormat(String fmt, long totalSeconds) {
        if (totalSeconds <= 0) return "0s";
        long d = totalSeconds / 86400;
        long h = (totalSeconds % 86400) / 3600;
        long m = (totalSeconds % 3600) / 60;
        long s = totalSeconds % 60;
        fmt = replaceToken(fmt, "d", d);
        fmt = replaceToken(fmt, "h", h);
        fmt = replaceToken(fmt, "m", m);
        fmt = replaceToken(fmt, "s", s);
        String result = fmt.trim().replaceAll(" {2,}", " ");
        return result.isBlank() ? "0s" : result;
    }

    /**
     * Replace a single {@code {token}} in the format string.
     * If {@code value == 0}: removes the entire segment
     * ({@code {token}} plus all following characters up to the next {@code {} or end).
     * Otherwise: replaces just the {@code {token}} placeholder with {@code value}.
     */
    private static String replaceToken(String fmt, String token, long value) {
        if (value == 0) {
            return fmt.replaceAll("\\{" + token + "\\}[^{]*", "");
        }
        return fmt.replaceFirst("\\{" + token + "\\}", String.valueOf(value));
    }

    private String stripColor(String s) {
        return s == null ? "" : s.replaceAll("&[0-9a-fk-orA-FK-OR]", "");
    }
}
