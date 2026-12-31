/*
 * Проект Main (портал НПК-2). Формат сообщения статистики для Rocket.Chat.
 */
package servlets.stats;

import java.util.ArrayList;
import java.util.List;

/**
 * Текст сообщения со статистикой изделия для Rocket.Chat
 * (как RoketBot/stats_service.format_stats_message):
 *
 *   Статистика «РК507-98.415М-220» за неделю (по 2026-12-31 18:00)
 *   Измерений: 842, партий МСК: 6
 *   Годных/брак (psi_journal): 812/30
 *   Параметры:
 *   • F0: N=842, мин=-18.4, макс=19.9, ср=0.7, мед=0.5, СКО=8.1, вне норм: 12
 *   ...
 *   Нормы (спецификация): точность при 25°C: -20..20; ...
 */
public final class StatsMessage {

    private StatsMessage() {
    }

    /** Заголовок периода. */
    public static String periodTitle(String period) {
        if ("day".equals(period)) {
            return "за сутки";
        }
        if ("week".equals(period)) {
            return "за неделю";
        }
        if ("month".equals(period)) {
            return "за месяц";
        }
        return "за всё время";
    }

    /** Полное сообщение. */
    public static String format(StatsWeb.ItemStats st, String generatedAt) {
        List<String> lines = new ArrayList<String>();
        lines.add("Статистика «" + st.item + "» " + periodTitle(st.period)
                + (generatedAt.length() > 0 ? " (по " + generatedAt + ")" : ""));
        int measured = 0;
        for (int i = 0; i < st.partyCount.size(); i++) {
            measured += st.partyCount.get(i).intValue();
        }
        lines.add("Измерений: " + measured + ", партий МСК: " + st.partyMsk.size());
        if (st.alln > 0 || st.good > 0 || st.bad > 0) {
            lines.add("Годных/брак (psi_journal): " + st.good + "/" + st.bad
                    + " (всего " + st.alln + ")");
        }
        if (!st.params.isEmpty()) {
            lines.add("Параметры:");
            for (StatsWeb.ParamResult p : st.params) {
                lines.add("• " + p.name + ": " + paramLine(p.stat));
            }
        } else {
            lines.add("Данных измерений за период нет.");
        }
        if (st.error != null && st.error.length() > 0) {
            lines.add("⚠ " + st.error);
        }
        return SpecNorms.join(lines, "\n");
    }

    /** Строка одного параметра. */
    public static String paramLine(StatsCalc.ParamStat s) {
        StringBuilder sb = new StringBuilder(96);
        sb.append("N=").append(s.n);
        if (s.n > 0) {
            sb.append(", мин=").append(SpecNorms.fmt(s.min));
            sb.append(", макс=").append(SpecNorms.fmt(s.max));
            sb.append(", ср=").append(fmt3(s.avg));
            sb.append(", мед=").append(fmt3(s.median));
            sb.append(", СКО=").append(fmt3(s.stdDev));
            if (s.bounds != null) {
                sb.append(", вне норм: ").append(s.out);
            }
        }
        return sb.toString();
    }

    private static String fmt3(double v) {
        return String.valueOf(StatsCalc.round(v, 3));
    }

    /** Короткий текст для истории выполнения задания (первые строки). */
    public static String shortResult(String full) {
        return RocketChat.cut(full, 500);
    }
}
