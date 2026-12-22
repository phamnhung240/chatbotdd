package nutrition;

public class Food {
    public String name;
    public String serving;   // ví dụ: 1 tô (500g)
    public double calories, protein, carb, fat; // trên 1 khẩu phần
    public String source;    // nguồn số liệu

    public Food(String name, String serving, double calories,
                double protein, double carb, double fat, String source) {
        this.name = name;
        this.serving = serving;
        this.calories = calories;
        this.protein = protein;
        this.carb = carb;
        this.fat = fat;
        this.source = source;
    }
}