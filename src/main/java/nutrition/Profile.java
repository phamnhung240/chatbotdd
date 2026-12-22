package nutrition;

import java.util.Locale;

public class Profile {
    public int age;
    public String gender = "";      // nam | nu | khac
    public double heightCm;
    public double weightKg;
    public String activity = "";    // it | vua | nhieu | vdv
    public String likes = "";
    public String dislikes = "";
    public String budget = "";
    public String conditions = "";
    public String allergies = "";
    public String diet = "";

    public boolean hasBasics() {
        return age > 0 && heightCm > 0 && weightKg > 0 && !gender.isEmpty();
    }

    public boolean isEmpty() {
        return !hasBasics() && activity.isEmpty() && likes.isEmpty() && dislikes.isEmpty()
                && budget.isEmpty() && conditions.isEmpty() && allergies.isEmpty() && diet.isEmpty();
    }

    public double bmi() {
        if (heightCm <= 0 || weightKg <= 0) return 0;
        double m = heightCm / 100.0;
        return weightKg / (m * m);
    }

    // Phân loại theo chuẩn châu Á - Thái Bình Dương
    public String bmiCategory() {
        double b = bmi();
        if (b <= 0) return "";
        if (b < 18.5) return "gầy";
        if (b < 23) return "Bình thường";
        if (b < 25) return "Thừa cân";
        return "Béo phì";
    }

    public double activityFactor() {
        switch (activity) {
            case "it": return 1.2;
            case "vua": return 1.55;
            case "nhieu": return 1.725;
            case "vdv": return 1.9;
            default: return 0;
        }
    }

    public String activityLabel() {
        switch (activity) {
            case "it": return "ít vận động";
            case "vua": return "vận động vừa";
            case "nhieu": return "vận động nhiều";
            case "vdv": return "vận động viên";
            default: return "";
        }
    }

    public String genderLabel() {
        switch (gender) {
            case "nam": return "nam";
            case "nu": return "nữ";
            default: return "khác";
        }
    }

     // BMR: năng lượng cơ thể dùng khi nghỉ ngơi (công thức Mifflin-St Jeor)
    public double bmr() {
        if (!hasBasics()) return 0;
        double v = 10 * weightKg + 6.25 * heightCm - 5 * age;
        v += gender.equals("nam") ? 5 : gender.equals("nu") ? -161 : -78;
        return Math.round(v);
    }

    // TDEE: tổng năng lượng mỗi ngày = BMR x hệ số vận động
    public double tdee() {
        if (!hasBasics() || activityFactor() == 0) return 0;
        return Math.round(bmr() * activityFactor());
    }

    // Khoảng cân nặng ứng với BMI 18,5 - 22,9 (chuẩn châu Á)
    public double healthyMinKg() {
        if (heightCm <= 0) return 0;
        double m = heightCm / 100.0;
        return Math.round(18.5 * m * m * 10) / 10.0;
    }

    public double healthyMaxKg() {
        if (heightCm <= 0) return 0;
        double m = heightCm / 100.0;
        return Math.round(22.9 * m * m * 10) / 10.0;
    }

    private static void line(StringBuilder sb, String label, String value) {
        if (value != null && !value.isEmpty()) sb.append("- ").append(label).append(": ").append(value).append("\n");
    }

    // Đoạn mô tả đưa vào prompt cho Gemini
    public String toPrompt() {
        if (isEmpty()) return "";
        StringBuilder sb = new StringBuilder("Hồ sơ người dùng (để cá nhân hóa lời khuyên, đừng liệt kê lại toàn bộ):\n");
        if (hasBasics()) {
            sb.append(String.format(Locale.US, "- Tuổi %d, giới tính %s, cao %.0f cm, nặng %.1f kg; BMI %.1f (%s).\n",
                    age, genderLabel(), heightCm, weightKg, bmi(), bmiCategory()));
        }
        if (tdee() > 0) {
            sb.append("- Mức vận động: ").append(activityLabel()).append(". Nhu cầu năng lượng ước tính khoảng ")
              .append((long) tdee()).append(" kcal/ngày (mỗi bữa chính khoảng ")
              .append(Math.round(tdee() / 3)).append(" kcal).\n");
        } else {
            line(sb, "Mức vận động", activityLabel());
        }
        line(sb, "Món thích", likes);
        line(sb, "Món không ăn", dislikes);
        line(sb, "Ngân sách mỗi bữa", budget);
        line(sb, "Bệnh nền", conditions);
        line(sb, "THỰC PHẨM DỊ ỨNG (tuyệt đối không gợi ý món chứa các thực phẩm này)", allergies);
        line(sb, "Chế độ ăn đặc biệt", diet);
        return sb.toString();
    }
}