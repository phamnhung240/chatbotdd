package nutrition;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;

public class NutritionService {
    private final FoodRepository repo;

    public NutritionService(FoodRepository repo) {
        this.repo = repo;
    }

    public double totalCalories(Map<String, Double> meal) { // tên món -> số khẩu phần
        double sum = 0;
        for (Map.Entry<String, Double> e : meal.entrySet()) {
            Food f = repo.findByName(e.getKey());
            if (f != null) sum += f.calories * e.getValue();
        }
        return sum;
    }

    public List<Food> suggest(double targetCalories) { // 3 món gần mục tiêu calo nhất
        List<Food> list = new ArrayList<>(repo.all());
        list.sort(Comparator.comparingDouble((Food f) -> Math.abs(f.calories - targetCalories)));
        return list.subList(0, Math.min(3, list.size()));
    }
}