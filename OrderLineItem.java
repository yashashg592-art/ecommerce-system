public class OrderLineItem {
    private String sku;
    private String productName;
    private int quantity;
    private double priceAtPurchase;

    public OrderLineItem(String sku, String productName, int quantity, double priceAtPurchase) {
        this.sku = sku;
        this.productName = productName;
        this.quantity = quantity;
        this.priceAtPurchase = priceAtPurchase;
    }

    public String getSku() { return sku; }
    public String getProductName() { return productName; }
    public int getQuantity() { return quantity; }
    public double getLineTotal() { return quantity * priceAtPurchase; }

    public String toJson() {
        return String.format(
            "{\"sku\":\"%s\",\"productName\":\"%s\",\"quantity\":%d,\"unitPrice\":%.2f,\"lineTotal\":%.2f}",
            escapeJson(sku), escapeJson(productName), quantity, priceAtPurchase, getLineTotal()
        );
    }

    private String escapeJson(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
