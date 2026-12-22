package nutrition;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

public class GoalPlanner {

    private static final double KCAL_PER_KG = 7700;   // ước tính năng lượng ứng với 1 kg thay đổi cân nặng
    private static final long WEEK_MS = 7L * 24 * 60 * 60 * 1000;
    private static final double MAX_GAIN_KCAL = 500;  // trần lượng calo dư mỗi ngày khi tăng cân

    public static class Milestone {
        public int week;
        public double weight;

        Milestone(int week, double weight) {
            this.week = week;
            this.weight = weight;
        }
    }

    public static class Plan {
        public String type = "";
        public String unit = "tuan";
        public boolean achieved, expired, limited;
        public double startWeight, currentWeight, targetWeight;
        public int totalWeeks, elapsedWeeks, remainingWeeks, neededWeeks;
        public double bmr, tdee, calories, dailyChange;
        public double weeklyRate, requestedRate, maxRate;
        public double proteinG, carbG, fatG;
        public int proteinPct, carbPct, fatPct;
        public double progressPct;
        public List<Milestone> milestones = new ArrayList<>();
        public List<String> notes = new ArrayList<>();
    }

    private static String f(double v, int digits) {
        return String.format(Locale.forLanguageTag("vi-VN"), "%." + digits + "f", v);
    }

    private static double clamp(double v) {
        return Math.max(0, Math.min(100, v));
    }

    private static double weightAt(String eff, double w, double target, double rate, int k) {
        double v;
        if (eff.equals("giam")) v = Math.max(target, w - rate * k);
        else if (eff.equals("tang")) v = Math.min(target, w + rate * k);
        else v = w;
        return Math.round(v * 10) / 10.0;
    }

    // Tính kế hoạch từ hồ sơ + mục tiêu. Dữ liệu không hợp lệ hoặc không an toàn thì ném IllegalArgumentException.
    public static Plan compute(Profile p, Goal g, long now) {
        if (!p.hasBasics() || p.activityFactor() == 0) {
            throw new IllegalArgumentException("Bạn cần điền đủ tuổi, giới tính, chiều cao, cân nặng và mức vận động trong Hồ sơ trước.");
        }
        String type = g.type == null ? "" : g.type;
        if (!type.equals("giam") && !type.equals("tang") && !type.equals("duytri")) {
            throw new IllegalArgumentException("Hãy chọn một mục tiêu: giảm cân, tăng cân hoặc duy trì sức khỏe.");
        }
        if (g.weeks < 1 || g.weeks > 104) {
            throw new IllegalArgumentException("Hãy nhập thời gian thực hiện, từ 1 tuần đến tối đa 2 năm.");
        }
        if (p.age < 18 && !type.equals("duytri")) {
            throw new IllegalArgumentException("Bạn dưới 18 tuổi, cơ thể đang phát triển nên chỉ nên chọn \"Duy trì sức khỏe\". "
                    + "Hãy hỏi bác sĩ hoặc chuyên gia dinh dưỡng trước khi tăng hay giảm cân.");
        }

        double w = p.weightKg;
        double bmi = p.bmi();
        double bmr = p.bmr();
        double tdee = p.tdee();
        double m = p.heightCm / 100.0;
        double start = g.startWeightKg > 0 ? g.startWeightKg : w;
        double target = g.targetWeightKg;

        // ----- Kiểm tra mục tiêu có an toàn không -----
        if (type.equals("giam")) {
            if (bmi < 18.5) {
                throw new IllegalArgumentException("BMI hiện tại của bạn dưới 18,5 (gầy) nên không nên giảm cân. Hãy chọn tăng cân hoặc duy trì sức khỏe.");
            }
            if (target <= 0) throw new IllegalArgumentException("Hãy nhập cân nặng mục tiêu.");
            if (target >= start) {
                throw new IllegalArgumentException("Cân nặng mục tiêu phải thấp hơn cân nặng lúc bắt đầu (" + f(start, 1) + " kg).");
            }
            if (target < p.healthyMinKg()) {
                throw new IllegalArgumentException("Cân nặng mục tiêu quá thấp: BMI sẽ dưới 18,5. Với chiều cao của bạn, mức tối thiểu khoảng "
                        + f(p.healthyMinKg(), 1) + " kg.");
            }
        } else if (type.equals("tang")) {
            if (bmi >= 25) {
                throw new IllegalArgumentException("BMI hiện tại của bạn từ 25 trở lên nên không nên chọn tăng cân. "
                        + "Hãy cân nhắc giảm cân hoặc duy trì; nếu muốn tăng cơ, hãy hỏi chuyên gia dinh dưỡng hoặc huấn luyện viên.");
            }
            if (target <= 0) throw new IllegalArgumentException("Hãy nhập cân nặng mục tiêu.");
            if (target <= start) {
                throw new IllegalArgumentException("Cân nặng mục tiêu phải cao hơn cân nặng lúc bắt đầu (" + f(start, 1) + " kg).");
            }
            double maxKg = 24.9 * m * m;
            if (target > maxKg) {
                throw new IllegalArgumentException("Cân nặng mục tiêu quá cao: BMI sẽ vượt 24,9. Với chiều cao của bạn, mức tối đa khoảng "
                        + f(maxKg, 1) + " kg.");
            }
        }

        Plan pl = new Plan();
        pl.type = type;
        pl.unit = "thang".equals(g.unit) ? "thang" : "tuan";
        pl.startWeight = start;
        pl.currentWeight = w;
        pl.bmr = bmr;
        pl.tdee = tdee;
        pl.totalWeeks = g.weeks;
        pl.elapsedWeeks = g.startDate > 0 ? (int) Math.max(0, (now - g.startDate) / WEEK_MS) : 0;
        pl.expired = pl.elapsedWeeks >= g.weeks;
        pl.remainingWeeks = Math.max(1, g.weeks - pl.elapsedWeeks);
        int remaining = pl.remainingWeeks;

        boolean achieved = (type.equals("giam") && w <= target) || (type.equals("tang") && w >= target);
        pl.achieved = achieved;
        pl.targetWeight = type.equals("duytri") ? w : target;
        String eff = achieved ? "duytri" : type;   // đạt mục tiêu rồi thì chuyển sang duy trì

        // ----- Calo mục tiêu -----
        double cal;
        if (eff.equals("giam")) {
            double remainingKg = w - target;
            pl.requestedRate = remainingKg / remaining;                 // kg/tuần cần để đúng hạn
            pl.maxRate = Math.min(1.0, w * 0.01);                       // trần an toàn: 1% cân nặng/tuần, tối đa 1 kg
            double rate = Math.min(pl.requestedRate, pl.maxRate);
            double deficit = rate * KCAL_PER_KG / 7;
            double floor = Math.max(1200, bmr);                         // không ăn thấp hơn BMR và 1.200 kcal
            cal = Math.ceil(Math.max(tdee - deficit, floor) / 10.0) * 10;
            if (cal >= tdee) {
                cal = Math.round(tdee / 10.0) * 10;
                pl.notes.add("Nhu cầu năng lượng của bạn đã khá thấp nên không thể giảm thêm calo một cách an toàn. Hãy tăng vận động để tạo thâm hụt.");
            }
            pl.dailyChange = cal - tdee;
            pl.weeklyRate = Math.max(0, -pl.dailyChange * 7 / KCAL_PER_KG);
            pl.limited = pl.requestedRate > pl.weeklyRate + 0.01;
            pl.neededWeeks = pl.weeklyRate > 0 ? (int) Math.ceil(remainingKg / pl.weeklyRate) : 0;
            if (pl.limited && pl.weeklyRate > 0) {
                pl.notes.add("Với thời gian bạn đặt, bạn cần giảm khoảng " + f(pl.requestedRate, 2)
                        + " kg/tuần, vượt mức an toàn. Kế hoạch được giới hạn ở " + f(pl.weeklyRate, 2)
                        + " kg/tuần; với tốc độ này bạn cần khoảng " + pl.neededWeeks + " tuần để đạt "
                        + f(target, 1) + " kg. Bạn có thể kéo dài thời gian cho phù hợp.");
            }
        } else if (eff.equals("tang")) {
            double remainingKg = target - w;
            pl.requestedRate = remainingKg / remaining;
            pl.maxRate = MAX_GAIN_KCAL * 7 / KCAL_PER_KG;               // ≈ 0,45 kg/tuần
            double rate = Math.min(pl.requestedRate, pl.maxRate);
            double surplus = rate * KCAL_PER_KG / 7;
            cal = Math.round((tdee + surplus) / 10.0) * 10;
            pl.dailyChange = cal - tdee;
            pl.weeklyRate = Math.max(0, pl.dailyChange * 7 / KCAL_PER_KG);
            pl.limited = pl.requestedRate > pl.weeklyRate + 0.01;
            pl.neededWeeks = pl.weeklyRate > 0 ? (int) Math.ceil(remainingKg / pl.weeklyRate) : 0;
            if (pl.limited && pl.weeklyRate > 0) {
                pl.notes.add("Với thời gian bạn đặt, bạn cần tăng khoảng " + f(pl.requestedRate, 2)
                        + " kg/tuần, nhanh hơn mức khuyến nghị. Kế hoạch được giới hạn ở " + f(pl.weeklyRate, 2)
                        + " kg/tuần; với tốc độ này bạn cần khoảng " + pl.neededWeeks + " tuần để đạt "
                        + f(target, 1) + " kg.");
            }
            pl.notes.add("Để tăng cơ thay vì tăng mỡ, hãy tập luyện sức mạnh đều đặn, ngủ đủ giấc và chia đạm đều ở các bữa.");
        } else {
            cal = Math.round(tdee / 10.0) * 10;
            pl.dailyChange = 0;
            pl.weeklyRate = 0;
            if (!achieved && bmi < 18.5) {
                pl.notes.add("BMI hiện tại dưới 18,5 (gầy). Bạn nên cân nhắc mục tiêu tăng cân.");
            } else if (!achieved && bmi >= 23) {
                pl.notes.add("BMI hiện tại từ 23 trở lên (thừa cân). Bạn có thể cân nhắc mục tiêu giảm cân.");
            }
        }
        cal = Math.max(cal, 1200);
        pl.calories = cal;

        // ----- Phân bổ đạm, carb, chất béo -----
        double proteinPerKg = eff.equals("duytri") ? 1.2 : 1.8;
        double fatShare = eff.equals("giam") ? 0.27 : eff.equals("tang") ? 0.25 : 0.28;
        double proteinG = Math.min(proteinPerKg * w, cal * 0.35 / 4);   // đạm tối đa 35% năng lượng
        double fatG = cal * fatShare / 9;
        double carbG = Math.max(0, (cal - proteinG * 4 - fatG * 9) / 4);
        pl.proteinG = Math.round(proteinG);
        pl.fatG = Math.round(fatG);
        pl.carbG = Math.round(carbG);
        pl.proteinPct = (int) Math.round(proteinG * 4 / cal * 100);
        pl.fatPct = (int) Math.round(fatG * 9 / cal * 100);
        pl.carbPct = 100 - pl.proteinPct - pl.fatPct;

        // ----- Tiến độ cân nặng -----
        if (type.equals("giam")) {
            pl.progressPct = clamp((start - w) / (start - target) * 100);
        } else if (type.equals("tang")) {
            pl.progressPct = clamp((w - start) / (target - start) * 100);
        }
        pl.progressPct = Math.round(pl.progressPct);

        // ----- Mốc theo thời gian (tuần hoặc tháng) -----
        int endWeek = pl.elapsedWeeks + remaining;
        boolean monthly = pl.unit.equals("thang") || remaining > 26;
        for (int a = pl.elapsedWeeks + 1; a < endWeek; a++) {
            if (!monthly || a % 4 == 0) {
                pl.milestones.add(new Milestone(a, weightAt(eff, w, target, pl.weeklyRate, a - pl.elapsedWeeks)));
            }
        }
        pl.milestones.add(new Milestone(endWeek, weightAt(eff, w, target, pl.weeklyRate, remaining)));

        return pl;
    }

    // Đoạn mô tả mục tiêu đưa vào prompt cho Gemini
    public static String promptFor(Profile p, Goal g) {
        if (g == null || g.type == null || g.type.isEmpty()) return "";
        try {
            Plan pl = compute(p, g, System.currentTimeMillis());
            StringBuilder sb = new StringBuilder("\nMục tiêu của người dùng: ");
            if (pl.achieved) {
                sb.append("đã đạt cân nặng mục tiêu, đang duy trì.");
            } else if (pl.type.equals("giam")) {
                sb.append("giảm cân từ ").append(f(pl.startWeight, 1)).append(" kg xuống ").append(f(pl.targetWeight, 1))
                  .append(" kg (hiện tại ").append(f(pl.currentWeight, 1)).append(" kg, còn ").append(pl.remainingWeeks).append(" tuần).");
            } else if (pl.type.equals("tang")) {
                sb.append("tăng cân và tăng cơ từ ").append(f(pl.startWeight, 1)).append(" kg lên ").append(f(pl.targetWeight, 1))
                  .append(" kg (hiện tại ").append(f(pl.currentWeight, 1)).append(" kg, còn ").append(pl.remainingWeeks).append(" tuần).");
            } else {
                sb.append("duy trì sức khỏe và cân nặng hiện tại.");
            }
            sb.append("\n- Năng lượng mục tiêu mỗi ngày khoảng ").append((long) pl.calories)
              .append(" kcal (mỗi bữa chính khoảng ").append(Math.round(pl.calories / 3)).append(" kcal); đạm khoảng ")
              .append((long) pl.proteinG).append(" g, carb khoảng ").append((long) pl.carbG)
              .append(" g, chất béo khoảng ").append((long) pl.fatG).append(" g.");
            sb.append("\n- Khi gợi ý món hoặc đánh giá bữa ăn, hãy bám theo mức năng lượng và tỉ lệ dinh dưỡng này.\n");
            return sb.toString();
        } catch (Exception e) {
            return "";
        }
    }
}