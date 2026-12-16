import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.stream.Collectors;

public class CustomerOrder {
    private String orderId;
    private String customerName;
    private String customerEmail;
    private String shippingCity;
    private String paymentMethod; // UPI, Credit Card, NetBanking, COD
    private String status;        // PLACED, PACKED, SHIPPED, DELIVERED, CANCELLED
    private List<OrderLineItem> items;
    private String createdAt;

    public CustomerOrder(String orderId, String customerName, String customerEmail,
                         String shippingCity, String paymentMethod, List<OrderLineItem> items) {
        this.orderId = orderId;
        this.customerName = customerName.trim();
        this.customerEmail = customerEmail.trim();
        this.shippingCity = shippingCity.trim();
        this.paymentMethod = paymentMethod.trim();
        this.status = "PLACED";
        this.items = items;
        this.createdAt = LocalDateTime.now().format(DateTimeFormatter.ofPattern("dd-MMM-yyyy HH:mm"));
    }

    public String getOrderId() { return orderId; }
    public String getCustomerName() { return customerName; }
    public synchronized String getStatus() { return status; }
    public synchronized void setStatus(String status) { this.status = status.toUpperCase().trim(); }
    public List<OrderLineItem> getItems() { return items; }

    // Computed Object Behavior: Subtotal, 18% GST, and Grand Total
    public double getSubtotal() {
        return items.stream().mapToDouble(OrderLineItem::getLineTotal).sum();
    }

    public double getGstTax() {
        return getSubtotal() * 0.18;
    }

    public double getGrandTotal() {
        return getSubtotal() + getGstTax();
    }

    public synchronized String toJson() {
        String itemsJson = "[" + items.stream().map(OrderLineItem::toJson).collect(Collectors.joining(",")) + "]";
        return String.format(
            "{\"orderId\":\"%s\",\"customerName\":\"%s\",\"customerEmail\":\"%s\"," +
            "\"shippingCity\":\"%s\",\"paymentMethod\":\"%s\",\"status\":\"%s\"," +
            "\"subtotal\":%.2f,\"gst\":%.2f,\"grandTotal\":%.2f,\"createdAt\":\"%s\",\"items\":%s}",
            escapeJson(orderId), escapeJson(customerName), escapeJson(customerEmail),
            escapeJson(shippingCity), escapeJson(paymentMethod), escapeJson(status),
            getSubtotal(), getGstTax(), getGrandTotal(), escapeJson(createdAt), itemsJson
        );
    }

    private String escapeJson(String val) {
        if (val == null) return "";
        return val.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}

