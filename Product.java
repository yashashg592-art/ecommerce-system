public class Product {
    private String sku;
    private String name;
    private String category; // Electronics, Fashion, Books, Home & Living
    private double unitPrice;
    private double discountPercent;
    private int stockQuantity;

    public Product(String sku, String name, String category,
                   double unitPrice, double discountPercent, int stockQuantity) {
        this.sku = sku.toUpperCase().trim();
        this.name = name.trim();
        this.category = category.trim();
        this.unitPrice = unitPrice;
        this.discountPercent = discountPercent;
        this.stockQuantity = stockQuantity;
    }

    // Getters & Setters (Encapsulation)
    public String getSku() { return sku; }
    public String getName() { return name; }
    public String getCategory() { return category; }
    public double getUnitPrice() { return unitPrice; }
    public double getDiscountPercent() { return discountPercent; }
    public synchronized int getStockQuantity() { return stockQuantity; }

    public synchronized void setUnitPrice(double unitPrice) { this.unitPrice = unitPrice; }
    public synchronized void setDiscountPercent(double discountPercent) { this.discountPercent = discountPercent; }
    public synchronized void setStockQuantity(int stockQuantity) { this.stockQuantity = stockQuantity; }

    // Computed Object Behavior: Net Selling Price after Discount
    public synchronized double getEffectivePrice() {
        return unitPrice * (1.0 - (discountPercent / 100.0));
    }

    // Computed Object Behavior: Real-Time Inventory Tier
    public synchronized String getStockStatus() {
        if (stockQuantity <= 0) return "Out of Stock";
        if (stockQuantity <= 5) return "Low Stock";
        return "In Stock";
    }

    // Thread-Safe Atomic Stock Deduction
    public synchronized void reserveStock(int qty) {
        if (qty <= 0) throw new IllegalArgumentException("Quantity must be greater than zero.");
        if (qty > stockQuantity) {
            throw new IllegalArgumentException("Insufficient stock for [" + name + "]. Available: " + stockQuantity);
        }
        this.stockQuantity -= qty;
    }

    // Thread-Safe Atomic Restock (On Order Cancellation or Warehouse Restock)
    public synchronized void addStock(int qty) {
        if (qty > 0) this.stockQuantity += qty;
    }

    public synchronized String toJson() {
        return String.format(
            "{\"sku\":\"%s\",\"name\":\"%s\",\"category\":\"%s\",\"unitPrice\":%.2f," +
            "\"discount\":%.1f,\"effectivePrice\":%.2f,\"stock\":%d,\"stockStatus\":\"%s\"}",
            escapeJson(sku), escapeJson(name), escapeJson(category), unitPrice,
            discountPercent, getEffectivePrice(), stockQuantity, escapeJson(getStockStatus())
        );
    }

    private String escapeJson(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
