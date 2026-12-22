package nutrition;

public class Goal {
    public String type = "";        // giam | tang | duytri
    public double targetWeightKg;   // cân nặng mục tiêu (giảm/tăng cân)
    public int weeks;               // tổng thời gian thực hiện (tính bằng tuần)
    public String unit = "tuan";    // cách đặt mốc: tuan | thang
    public double startWeightKg;    // cân nặng lúc bắt đầu
    public long startDate;          // thời điểm bắt đầu (mili giây)
}