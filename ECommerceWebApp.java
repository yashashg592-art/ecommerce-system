import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import com.sun.net.httpserver.HttpServer;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.Collectors;

public class ECommerceWebApp {

    private static final Map<String, Product> productCatalog = new ConcurrentHashMap<>();
    private static final List<CustomerOrder> orderLedger = new CopyOnWriteArrayList<>();
    private static final AtomicInteger orderCounter = new AtomicInteger(7001);

    public static void main(String[] args) throws IOException {
        seedInitialStoreData();

        int port = Integer.parseInt(System.getenv().getOrDefault("PORT", "8080"));
        HttpServer server = HttpServer.create(new InetSocketAddress(port), 0);

        server.createContext("/", new FrontendHandler());
        server.createContext("/api/products", new ProductApiHandler());
        server.createContext("/api/orders", new OrderApiHandler());

        server.setExecutor(null);
        System.out.println("====================================================");
        System.out.println(" E-Commerce Product & Order System is LIVE!");
        System.out.println(" Open in browser: http://localhost:" + port);
        System.out.println("====================================================");
        server.start();
    }

    private static void seedInitialStoreData() {
        addProduct(new Product("SKU101", "Sony WH-1000XM5 Headphones", "Electronics", 29990.00, 15.0, 14));
        addProduct(new Product("SKU102", "Apple MacBook Air M3 Sleeve", "Electronics", 3499.00, 10.0, 25));
        addProduct(new Product("SKU201", "Louis Philippe Formal Blazer", "Fashion", 6499.00, 20.0, 4));
        addProduct(new Product("SKU202", "Nike Jordan Stay Loyal 3", "Fashion", 10295.00, 5.0, 9));
        addProduct(new Product("SKU301", "Clean Code (Robert C. Martin)", "Books", 1250.00, 12.0, 30));
        addProduct(new Product("SKU401", "Ergonomic Mesh Study Chair", "Home & Living", 11500.00, 18.0, 3));

        // Seed 2 initial orders
        Product p1 = productCatalog.get("SKU101");
        Product p2 = productCatalog.get("SKU301");
        List<OrderLineItem> sampleItems = Arrays.asList(
            new OrderLineItem(p1.getSku(), p1.getName(), 1, p1.getEffectivePrice()),
            new OrderLineItem(p2.getSku(), p2.getName(), 2, p2.getEffectivePrice())
        );
        CustomerOrder o1 = new CustomerOrder("ORD7000", "Yashash Gowda N", "yashash@amc.edu.in", "Bengaluru", "UPI", sampleItems);
        o1.setStatus("SHIPPED");
        orderLedger.add(o1);
    }

    private static void addProduct(Product p) {
        productCatalog.put(p.getSku(), p);
    }

    // =========================================================================
    // API 1: Product Catalog & Inventory Management (GET, POST, PUT, DELETE)
    // =========================================================================
    static class ProductApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String method = exchange.getRequestMethod();
            String query = exchange.getRequestURI().getQuery();

            try {
                if ("GET".equals(method)) {
                    Map<String, String> params = parseParams(query);
                    String search = params.getOrDefault("search", "").toLowerCase();
                    String category = params.getOrDefault("category", "ALL");

                    List<Product> filtered = productCatalog.values().stream()
                        .filter(p -> "ALL".equals(category) || p.getCategory().equalsIgnoreCase(category))
                        .filter(p -> search.isEmpty() ||
                                     p.getSku().toLowerCase().contains(search) ||
                                     p.getName().toLowerCase().contains(search))
                        .sorted(Comparator.comparing(Product::getSku))
                        .collect(Collectors.toList());

                    String json = "[" + filtered.stream().map(Product::toJson).collect(Collectors.joining(",")) + "]";
                    sendJson(exchange, 200, json);

                } else if ("POST".equals(method)) {
                    Map<String, String> data = parseParams(readStream(exchange.getRequestBody()));
                    String sku = data.get("sku").toUpperCase().trim();
                    String name = data.get("name");
                    String category = data.get("category");
                    double price = Double.parseDouble(data.get("price"));
                    double discount = Double.parseDouble(data.getOrDefault("discount", "0"));
                    int stock = Integer.parseInt(data.get("stock"));

                    if (sku.isEmpty() || name == null || name.trim().isEmpty()) {
                        throw new IllegalArgumentException("SKU and Product Name are required.");
                    }
                    if (price <= 0 || stock < 0 || discount < 0 || discount > 90) {
                        throw new IllegalArgumentException("Invalid price, stock, or discount values.");
                    }
                    if (productCatalog.containsKey(sku)) {
                        throw new IllegalArgumentException("Product SKU [" + sku + "] already exists!");
                    }

                    Product prod = new Product(sku, name, category, price, discount, stock);
                    addProduct(prod);
                    sendJson(exchange, 200, prod.toJson());

                } else if ("PUT".equals(method)) {
                    // Quick Restock Endpoint (+5 units)
                    Map<String, String> params = parseParams(query);
                    String sku = params.getOrDefault("sku", "").toUpperCase();
                    int addQty = Integer.parseInt(params.getOrDefault("add", "5"));
                    Product p = productCatalog.get(sku);
                    if (p == null) throw new IllegalArgumentException("Product SKU not found.");
                    p.addStock(addQty);
                    sendJson(exchange, 200, p.toJson());

                } else if ("DELETE".equals(method)) {
                    Map<String, String> params = parseParams(query);
                    String sku = params.getOrDefault("sku", "").toUpperCase();
                    if (productCatalog.remove(sku) != null) {
                        sendJson(exchange, 200, "{\"status\":\"deleted\"}");
                    } else {
                        sendJson(exchange, 404, "{\"error\":\"SKU not found\"}");
                    }
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                }
            } catch (Exception e) {
                sendJson(exchange, 400, "{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}");
            }
        }
    }

    // =========================================================================
    // API 2: Order Checkout & Fulfillment Pipeline (GET, POST, PUT)
    // =========================================================================
    static class OrderApiHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            String method = exchange.getRequestMethod();
            try {
                if ("GET".equals(method)) {
                    String json = "[" + orderLedger.stream().map(CustomerOrder::toJson).collect(Collectors.joining(",")) + "]";
                    sendJson(exchange, 200, json);

                } else if ("POST".equals(method)) {
                    // Place Order from Cart: cartItems formatted as "SKU101:2,SKU301:1"
                    Map<String, String> data = parseParams(readStream(exchange.getRequestBody()));
                    String customerName = data.get("customerName");
                    String customerEmail = data.get("customerEmail");
                    String shippingCity = data.get("shippingCity");
                    String paymentMethod = data.get("paymentMethod");
                    String cartSpec = data.get("cartItems");

                    if (customerName == null || customerName.trim().isEmpty() || cartSpec == null || cartSpec.trim().isEmpty()) {
                        throw new IllegalArgumentException("Customer name and at least one cart item are required.");
                    }

                    String[] pairs = cartSpec.split(",");
                    List<OrderLineItem> lineItems = new ArrayList<>();
                    Map<Product, Integer> reservations = new LinkedHashMap<>();

                    // Phase 1: Validate all items & stock availability before mutating
                    for (String pair : pairs) {
                        String[] parts = pair.split(":");
                        String sku = parts[0].toUpperCase().trim();
                        int qty = Integer.parseInt(parts[1].trim());
                        Product prod = productCatalog.get(sku);
                        if (prod == null) throw new IllegalArgumentException("Product [" + sku + "] no longer exists.");
                        if (qty <= 0 || prod.getStockQuantity() < qty) {
                            throw new IllegalArgumentException("Insufficient stock for " + prod.getName() + " (Available: " + prod.getStockQuantity() + ")");
                        }
                        reservations.put(prod, qty);
                    }

                    // Phase 2: Reserve inventory atomically & build OrderLineItems
                    for (Map.Entry<Product, Integer> entry : reservations.entrySet()) {
                        Product prod = entry.getKey();
                        int qty = entry.getValue();
                        prod.reserveStock(qty);
                        lineItems.add(new OrderLineItem(prod.getSku(), prod.getName(), qty, prod.getEffectivePrice()));
                    }

                    String orderId = "ORD" + orderCounter.getAndIncrement();
                    CustomerOrder order = new CustomerOrder(orderId, customerName, customerEmail, shippingCity, paymentMethod, lineItems);
                    orderLedger.add(0, order);
                    sendJson(exchange, 200, order.toJson());

                } else if ("PUT".equals(method)) {
                    // Update Fulfillment Status or Cancel Order (with Automatic Stock Restoration)
                    Map<String, String> params = parseParams(exchange.getRequestURI().getQuery());
                    String orderId = params.getOrDefault("orderId", "").toUpperCase();
                    String newStatus = params.getOrDefault("status", "").toUpperCase();

                    CustomerOrder target = orderLedger.stream()
                        .filter(o -> o.getOrderId().equals(orderId))
                        .findFirst()
                        .orElseThrow(() -> new IllegalArgumentException("Order [" + orderId + "] not found."));

                    String oldStatus = target.getStatus();
                    if ("CANCELLED".equals(oldStatus)) {
                        throw new IllegalStateException("Cancelled orders cannot be modified.");
                    }

                    // If transitioning to CANCELLED, automatically return reserved quantities to Product catalog
                    if ("CANCELLED".equals(newStatus)) {
                        for (OrderLineItem item : target.getItems()) {
                            Product p = productCatalog.get(item.getSku());
                            if (p != null) p.addStock(item.getQuantity());
                        }
                    }

                    target.setStatus(newStatus);
                    sendJson(exchange, 200, target.toJson());
                } else {
                    sendJson(exchange, 405, "{\"error\":\"Method Not Allowed\"}");
                }
            } catch (Exception e) {
                sendJson(exchange, 400, "{\"error\":\"" + e.getMessage().replace("\"", "'") + "\"}");
            }
        }
    }

    private static String readStream(InputStream is) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] data = new byte[1024];
        int nRead;
        while ((nRead = is.read(data, 0, data.length)) != -1) {
            buffer.write(data, 0, nRead);
        }
        return new String(buffer.toByteArray(), StandardCharsets.UTF_8);
    }

    private static Map<String, String> parseParams(String query) {
        Map<String, String> map = new HashMap<>();
        if (query == null || query.isEmpty()) return map;
        for (String param : query.split("&")) {
            String[] pair = param.split("=", 2);
            if (pair.length == 2) {
                try {
                    map.put(URLDecoder.decode(pair[0], "UTF-8"), URLDecoder.decode(pair[1], "UTF-8"));
                } catch (Exception ignored) {}
            }
        }
        return map;
    }

    private static void sendJson(HttpExchange exchange, int code, String json) throws IOException {
        byte[] bytes = json.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type", "application/json; charset=UTF-8");
        exchange.sendResponseHeaders(code, bytes.length);
        try (OutputStream os = exchange.getResponseBody()) {
            os.write(bytes);
        }
    }

    // =========================================================================
    // FRONTEND UI: E-Commerce Storefront, Shopping Cart & Order Fulfillment
    // =========================================================================
    static class FrontendHandler implements HttpHandler {
        @Override
        public void handle(HttpExchange exchange) throws IOException {
            byte[] bytes = getHtmlPage().getBytes(StandardCharsets.UTF_8);
            exchange.getResponseHeaders().set("Content-Type", "text/html; charset=UTF-8");
            exchange.sendResponseHeaders(200, bytes.length);
            try (OutputStream os = exchange.getResponseBody()) {
                os.write(bytes);
            }
        }

        private String getHtmlPage() {
            return "<!DOCTYPE html>\n"
                + "<html lang=\"en\">\n"
                + "<head>\n"
                + "    <meta charset=\"UTF-8\">\n"
                + "    <meta name=\"viewport\" content=\"width=device-width, initial-scale=1.0\">\n"
                + "    <title>E-Commerce Product & Order Management System (Java OOP)</title>\n"
                + "    <style>\n"
                + "        :root { --primary: #ea580c; --primary-dark: #c2410c; --bg: #f8fafc; --card: #ffffff; --text: #0f172a; --muted: #64748b; --border: #e2e8f0; --success: #15803d; --danger: #dc2626; }\n"
                + "        * { box-sizing: border-box; margin: 0; padding: 0; font-family: -apple-system, BlinkMacSystemFont, 'Segoe UI', sans-serif; }\n"
                + "        body { background: var(--bg); color: var(--text); padding: 22px; }\n"
                + "        .container { max-width: 1320px; margin: 0 auto; }\n"
                + "        header { display: flex; justify-content: space-between; align-items: center; margin-bottom: 20px; flex-wrap: wrap; gap: 12px; }\n"
                + "        h1 { font-size: 1.55rem; }\n"
                + "        .badge { background: #ffedd5; color: var(--primary-dark); padding: 5px 12px; border-radius: 999px; font-size: 0.8rem; font-weight: 600; }\n"
                + "        .stats-grid { display: grid; grid-template-columns: repeat(auto-fit, minmax(210px, 1fr)); gap: 14px; margin-bottom: 20px; }\n"
                + "        .stat-card { background: var(--card); padding: 16px; border-radius: 10px; border: 1px solid var(--border); }\n"
                + "        .stat-card h3 { font-size: 0.78rem; color: var(--muted); text-transform: uppercase; }\n"
                + "        .stat-card .val { font-size: 1.65rem; font-weight: 700; margin-top: 5px; color: var(--primary); }\n"
                + "        .tabs { display: flex; gap: 10px; margin-bottom: 20px; border-bottom: 2px solid var(--border); padding-bottom: 10px; }\n"
                + "        .tab-btn { padding: 9px 18px; border: none; border-radius: 6px; font-weight: 600; cursor: pointer; background: #e2e8f0; color: #334155; font-size: 0.92rem; }\n"
                + "        .tab-btn.active { background: var(--primary); color: white; }\n"
                + "        .hidden { display: none; }\n"
                + "        .store-grid { display: grid; grid-template-columns: 1fr 370px; gap: 22px; align-items: start; }\n"
                + "        @media (max-width: 980px) { .store-grid { grid-template-columns: 1fr; } }\n"
                + "        .product-cards { display: grid; grid-template-columns: repeat(auto-fill, minmax(250px, 1fr)); gap: 16px; }\n"
                + "        .p-card { background: var(--card); border: 1px solid var(--border); border-radius: 10px; padding: 16px; display: flex; flex-direction: column; justify-content: space-between; }\n"
                + "        .panel { background: var(--card); padding: 20px; border-radius: 10px; border: 1px solid var(--border); box-shadow: 0 1px 2px rgba(0,0,0,0.04); margin-bottom: 18px; }\n"
                + "        .panel h2 { font-size: 1.1rem; margin-bottom: 14px; padding-bottom: 8px; border-bottom: 1px solid var(--border); }\n"
                + "        .form-group { margin-bottom: 12px; }\n"
                + "        label { display: block; font-size: 0.82rem; font-weight: 600; margin-bottom: 4px; color: #334155; }\n"
                + "        input, select { width: 100%; padding: 8px 11px; border: 1px solid var(--border); border-radius: 6px; font-size: 0.9rem; }\n"
                + "        .btn { width: 100%; padding: 10px; border: none; border-radius: 6px; font-weight: 600; cursor: pointer; font-size: 0.92rem; }\n"
                + "        .btn-primary { background: var(--primary); color: white; }\n"
                + "        .btn-primary:hover { background: var(--primary-dark); }\n"
                + "        .btn-primary:disabled { background: #cbd5e1; cursor: not-allowed; }\n"
                + "        .btn-sm { padding: 5px 10px; font-size: 0.78rem; width: auto; border-radius: 4px; }\n"
                + "        .pill { padding: 3px 8px; border-radius: 999px; font-size: 0.74rem; font-weight: 600; display: inline-block; }\n"
                + "        .pill-ok { background: #dcfce7; color: #15803d; }\n"
                + "        .pill-warn { background: #fef3c7; color: #b45309; }\n"
                + "        .pill-out { background: #fee2e2; color: #b91c1c; }\n"
                + "        table { width: 100%; border-collapse: collapse; font-size: 0.88rem; }\n"
                + "        th, td { text-align: left; padding: 10px 9px; border-bottom: 1px solid var(--border); }\n"
                + "        th { background: #f8fafc; font-weight: 600; }\n"
                + "        .cart-item { display: flex; justify-content: space-between; align-items: center; padding: 8px 0; border-bottom: 1px solid var(--border); font-size: 0.88rem; }\n"
                + "        .alert { padding: 9px 12px; border-radius: 6px; margin-bottom: 12px; font-size: 0.85rem; display: none; }\n"
                + "        .alert-error { background: #fee2e2; color: #991b1b; }\n"
                + "        .alert-success { background: #dcfce7; color: #166534; }\n"
                + "    </style>\n"
                + "</head>\n"
                + "<body>\n"
                + "<div class=\"container\">\n"
                + "    <header>\n"
                + "        <div>\n"
                + "            <h1>E-Commerce Product & Order Management System</h1>\n"
                + "            <p style=\"color: var(--muted); font-size: 0.88rem; margin-top: 3px;\">Object-Oriented Catalog &bull; Atomic Cart Checkout &bull; Automated Fulfillment & Restock</p>\n"
                + "        </div>\n"
                + "        <span class=\"badge\">Java OOP Commerce Case Study</span>\n"
                + "    </header>\n"
                + "    <div class=\"stats-grid\">\n"
                + "        <div class=\"stat-card\"><h3>Catalog SKUs</h3><div class=\"val\" id=\"statSkus\">0</div></div>\n"
                + "        <div class=\"stat-card\"><h3>Total Stock Units</h3><div class=\"val\" id=\"statUnits\">0</div></div>\n"
                + "        <div class=\"stat-card\"><h3>Customer Orders</h3><div class=\"val\" id=\"statOrders\">0</div></div>\n"
                + "        <div class=\"stat-card\"><h3>Gross Revenue (Inc. GST)</h3><div class=\"val\" id=\"statRevenue\" style=\"color:#15803d;\">₹0</div></div>\n"
                + "    </div>\n"
                + "\n"
                + "    <div class=\"tabs\">\n"
                + "        <button class=\"tab-btn active\" onclick=\"switchTab('storeTab', this)\">1. Storefront & Shopping Cart</button>\n"
                + "        <button class=\"tab-btn\" onclick=\"switchTab('ordersTab', this)\">2. Order Fulfillment Pipeline</button>\n"
                + "        <button class=\"tab-btn\" onclick=\"switchTab('adminTab', this)\">3. Product Catalog Admin</button>\n"
                + "    </div>\n"
                + "\n"
                + "    <!-- TAB 1: STOREFRONT & CART -->\n"
                + "    <div id=\"storeTab\">\n"
                + "        <div class=\"store-grid\">\n"
                + "            <div>\n"
                + "                <div style=\"display:flex; gap:10px; margin-bottom:16px;\">\n"
                + "                    <input type=\"text\" id=\"searchProd\" placeholder=\"Search product name or SKU...\" oninput=\"loadProducts()\">\n"
                + "                    <select id=\"catFilter\" style=\"max-width:190px;\" onchange=\"loadProducts()\">\n"
                + "                        <option value=\"ALL\">All Categories</option>\n"
                + "                        <option value=\"Electronics\">Electronics</option>\n"
                + "                        <option value=\"Fashion\">Fashion</option>\n"
                + "                        <option value=\"Books\">Books</option>\n"
                + "                        <option value=\"Home & Living\">Home & Living</option>\n"
                + "                    </select>\n"
                + "                </div>\n"
                + "                <div class=\"product-cards\" id=\"productGrid\"></div>\n"
                + "            </div>\n"
                + "\n"
                + "            <div class=\"panel\">\n"
                + "                <h2>Shopping Cart & Checkout</h2>\n"
                + "                <div id=\"cartAlert\" class=\"alert\"></div>\n"
                + "                <div id=\"cartItemsList\" style=\"margin-bottom:14px;\"></div>\n"
                + "                <div style=\"background:#f8fafc; padding:12px; border-radius:8px; margin-bottom:14px; font-size:0.88rem;\">\n"
                + "                    <div style=\"display:flex; justify-content:space-between; margin-bottom:4px;\"><span>Subtotal:</span><strong id=\"cartSub\">₹0.00</strong></div>\n"
                + "                    <div style=\"display:flex; justify-content:space-between; margin-bottom:4px;\"><span>GST (18%):</span><span id=\"cartGst\">₹0.00</span></div>\n"
                + "                    <div style=\"display:flex; justify-content:space-between; font-size:1rem; padding-top:6px; border-top:1px solid var(--border);\"><strong>Grand Total:</strong><strong style=\"color:var(--primary);\" id=\"cartTotal\">₹0.00</strong></div>\n"
                + "                </div>\n"
                + "                <form id=\"checkoutForm\">\n"
                + "                    <div class=\"form-group\"><label>Customer Name</label><input type=\"text\" id=\"custName\" placeholder=\"Full Name\" required></div>\n"
                + "                    <div class=\"form-group\"><label>Email Address</label><input type=\"email\" id=\"custEmail\" placeholder=\"email@domain.com\" required></div>\n"
                + "                    <div style=\"display:grid; grid-template-columns:1fr 1fr; gap:8px;\">\n"
                + "                        <div class=\"form-group\"><label>Shipping City</label><input type=\"text\" id=\"custCity\" value=\"Bengaluru\" required></div>\n"
                + "                        <div class=\"form-group\"><label>Payment Mode</label>\n"
                + "                            <select id=\"payMode\"><option value=\"UPI\">UPI Instant</option><option value=\"Credit Card\">Credit Card</option><option value=\"NetBanking\">NetBanking</option><option value=\"COD\">Cash on Delivery</option></select>\n"
                + "                        </div>\n"
                + "                    </div>\n"
                + "                    <button type=\"submit\" class=\"btn btn-primary\" id=\"placeOrderBtn\">Place CustomerOrder &rarr;</button>\n"
                + "                </form>\n"
                + "            </div>\n"
                + "        </div>\n"
                + "    </div>\n"
                + "\n"
                + "    <!-- TAB 2: ORDER FULFILLMENT PIPELINE -->\n"
                + "    <div id=\"ordersTab\" class=\"panel hidden\">\n"
                + "        <div style=\"display:flex; justify-content:space-between; align-items:center; margin-bottom:14px;\">\n"
                + "            <h2 style=\"border:none; margin:0; padding:0;\">CustomerOrder Fulfillment & Logistics</h2>\n"
                + "            <button class=\"btn btn-sm btn-primary\" onclick=\"exportOrdersCSV()\">Export Sales CSV</button>\n"
                + "        </div>\n"
                + "        <div style=\"overflow-x:auto;\">\n"
                + "            <table>\n"
                + "                <thead><tr><th>Order ID</th><th>Customer & City</th><th>Line Items</th><th>Grand Total</th><th>Payment</th><th>Status</th><th>Update Fulfillment</th></tr></thead>\n"
                + "                <tbody id=\"ordersTableBody\"></tbody>\n"
                + "            </table>\n"
                + "        </div>\n"
                + "    </div>\n"
                + "\n"
                + "    <!-- TAB 3: PRODUCT CATALOG ADMIN -->\n"
                + "    <div id=\"adminTab\" class=\"panel hidden\">\n"
                + "        <h2>Register New Product Object</h2>\n"
                + "        <div id=\"adminAlert\" class=\"alert\"></div>\n"
                + "        <form id=\"productForm\" style=\"display:grid; grid-template-columns:repeat(auto-fit, minmax(180px, 1fr)); gap:12px; align-items:end; margin-bottom:22px;\">\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>SKU ID</label><input type=\"text\" id=\"pSku\" placeholder=\"e.g., SKU501\" required></div>\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>Product Name</label><input type=\"text\" id=\"pName\" placeholder=\"Product title\" required></div>\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>Category</label>\n"
                + "                <select id=\"pCat\"><option value=\"Electronics\">Electronics</option><option value=\"Fashion\">Fashion</option><option value=\"Books\">Books</option><option value=\"Home & Living\">Home & Living</option></select>\n"
                + "            </div>\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>Unit Price (₹)</label><input type=\"number\" id=\"pPrice\" step=\"0.01\" min=\"1\" required></div>\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>Discount (%)</label><input type=\"number\" id=\"pDisc\" min=\"0\" max=\"90\" value=\"10\" required></div>\n"
                + "            <div class=\"form-group\" style=\"margin:0;\"><label>Initial Stock</label><input type=\"number\" id=\"pStock\" min=\"0\" value=\"15\" required></div>\n"
                + "            <button type=\"submit\" class=\"btn btn-primary\">Add Product</button>\n"
                + "        </form>\n"
                + "        <table>\n"
                + "            <thead><tr><th>SKU</th><th>Product Name</th><th>Category</th><th>MRP</th><th>Discount</th><th>Selling Price</th><th>Stock</th><th>Quick Actions</th></tr></thead>\n"
                + "            <tbody id=\"adminProdBody\"></tbody>\n"
                + "        </table>\n"
                + "    </div>\n"
                + "</div>\n"
                + "<script>\n"
                + "    let productsCache = [], ordersCache = [], cart = {};\n"
                + "\n"
                + "    function switchTab(tabId, btn) {\n"
                + "        ['storeTab', 'ordersTab', 'adminTab'].forEach(id => document.getElementById(id).classList.add('hidden'));\n"
                + "        document.getElementById(tabId).classList.remove('hidden');\n"
                + "        document.querySelectorAll('.tab-btn').forEach(b => b.classList.remove('active'));\n"
                + "        btn.classList.add('active');\n"
                + "        refreshAll();\n"
                + "    }\n"
                + "\n"
                + "    async function refreshAll() {\n"
                + "        await loadProducts();\n"
                + "        await loadOrders();\n"
                + "    }\n"
                + "\n"
                + "    async function loadProducts() {\n"
                + "        const search = encodeURIComponent(document.getElementById('searchProd').value);\n"
                + "        const cat = encodeURIComponent(document.getElementById('catFilter').value);\n"
                + "        const res = await fetch('/api/products?search=' + search + '&category=' + cat);\n"
                + "        productsCache = await res.json();\n"
                + "\n"
                + "        document.getElementById('statSkus').innerText = productsCache.length;\n"
                + "        document.getElementById('statUnits').innerText = productsCache.reduce((s, p) => s + p.stock, 0);\n"
                + "\n"
                + "        document.getElementById('productGrid').innerHTML = productsCache.map(p => {\n"
                + "            const pillCls = p.stockStatus === 'In Stock' ? 'pill-ok' : (p.stockStatus === 'Low Stock' ? 'pill-warn' : 'pill-out');\n"
                + "            return '<div class=\"p-card\">'\n"
                + "                + '<div><div style=\"display:flex; justify-content:space-between; margin-bottom:8px;\"><small style=\"color:#64748b; font-weight:600;\">' + p.sku + ' &bull; ' + p.category + '</small><span class=\"pill ' + pillCls + '\">' + p.stockStatus + ' (' + p.stock + ')</span></div>'\n"
                + "                + '<h3 style=\"font-size:1rem; margin-bottom:8px;\">' + p.name + '</h3>'\n"
                + "                + '<div style=\"margin-bottom:12px;\"><strong style=\"font-size:1.15rem; color:var(--primary);\">₹' + p.effectivePrice.toLocaleString('en-IN', {minimumFractionDigits:2}) + '</strong> '\n"
                + "                + (p.discount > 0 ? '<small style=\"text-decoration:line-through; color:#94a3b8;\">₹' + p.unitPrice.toFixed(0) + '</small> <span class=\"pill pill-ok\">' + p.discount + '% OFF</span>' : '') + '</div></div>'\n"
                + "                + '<button class=\"btn btn-primary\" ' + (p.stock <= 0 ? 'disabled' : '') + ' onclick=\"addToCart(\\'' + p.sku + '\\')\">'\n"
                + "                + (p.stock <= 0 ? 'Out of Stock' : '+ Add to Cart') + '</button></div>';\n"
                + "        }).join('');\n"
                + "\n"
                + "        document.getElementById('adminProdBody').innerHTML = productsCache.map(p => '<tr>'\n"
                + "            + '<td><strong>' + p.sku + '</strong></td><td>' + p.name + '</td><td>' + p.category + '</td>'\n"
                + "            + '<td>₹' + p.unitPrice.toFixed(2) + '</td><td>' + p.discount + '%</td>'\n"
                + "            + '<td><strong>₹' + p.effectivePrice.toFixed(2) + '</strong></td><td>' + p.stock + ' units</td>'\n"
                + "            + '<td><button class=\"btn btn-sm\" style=\"background:#dcfce7; color:#15803d;\" onclick=\"restockProduct(\\'' + p.sku + '\\')\">+5 Stock</button> '\n"
                + "            + '<button class=\"btn btn-sm\" style=\"background:#fee2e2; color:#dc2626;\" onclick=\"deleteProduct(\\'' + p.sku + '\\')\">Delete</button></td></tr>').join('');\n"
                + "        renderCart();\n"
                + "    }\n"
                + "\n"
                + "    function addToCart(sku) {\n"
                + "        const prod = productsCache.find(p => p.sku === sku);\n"
                + "        if (!prod) return;\n"
                + "        const currentQty = cart[sku] || 0;\n"
                + "        if (currentQty + 1 > prod.stock) { alert('Cannot exceed available stock (' + prod.stock + ').'); return; }\n"
                + "        cart[sku] = currentQty + 1;\n"
                + "        renderCart();\n"
                + "    }\n"
                + "\n"
                + "    function removeFromCart(sku) {\n"
                + "        delete cart[sku];\n"
                + "        renderCart();\n"
                + "    }\n"
                + "\n"
                + "    function renderCart() {\n"
                + "        const container = document.getElementById('cartItemsList');\n"
                + "        const skus = Object.keys(cart);\n"
                + "        if (skus.length === 0) {\n"
                + "            container.innerHTML = '<p style=\"color:#64748b; font-size:0.88rem; text-align:center; padding:12px 0;\">Your cart is empty. Add products from the catalog.</p>';\n"
                + "            document.getElementById('cartSub').innerText = '₹0.00';\n"
                + "            document.getElementById('cartGst').innerText = '₹0.00';\n"
                + "            document.getElementById('cartTotal').innerText = '₹0.00';\n"
                + "            return;\n"
                + "        }\n"
                + "        let sub = 0;\n"
                + "        container.innerHTML = skus.map(sku => {\n"
                + "            const p = productsCache.find(item => item.sku === sku);\n"
                + "            if (!p) return '';\n"
                + "            const line = p.effectivePrice * cart[sku];\n"
                + "            sub += line;\n"
                + "            return '<div class=\"cart-item\"><div><strong>' + p.name + '</strong><br><small style=\"color:#64748b\">Qty: ' + cart[sku] + ' &times; ₹' + p.effectivePrice.toFixed(2) + '</small></div>'\n"
                + "                + '<div><strong>₹' + line.toFixed(2) + '</strong> <button class=\"btn btn-sm\" style=\"background:#fee2e2; color:#dc2626; margin-left:6px;\" onclick=\"removeFromCart(\\'' + sku + '\\')\">&times;</button></div></div>';\n"
                + "        }).join('');\n"
                + "        const gst = sub * 0.18;\n"
                + "        document.getElementById('cartSub').innerText = '₹' + sub.toLocaleString('en-IN', {minimumFractionDigits:2});\n"
                + "        document.getElementById('cartGst').innerText = '₹' + gst.toLocaleString('en-IN', {minimumFractionDigits:2});\n"
                + "        document.getElementById('cartTotal').innerText = '₹' + (sub + gst).toLocaleString('en-IN', {minimumFractionDigits:2});\n"
                + "    }\n"
                + "\n"
                + "    document.getElementById('checkoutForm').addEventListener('submit', async (e) => {\n"
                + "        e.preventDefault();\n"
                + "        const skus = Object.keys(cart);\n"
                + "        if (skus.length === 0) { showBanner('cartAlert', 'Add at least one item to cart first!', true); return; }\n"
                + "        const cartSpec = skus.map(s => s + ':' + cart[s]).join(',');\n"
                + "        const params = new URLSearchParams({\n"
                + "            customerName: document.getElementById('custName').value,\n"
                + "            customerEmail: document.getElementById('custEmail').value,\n"
                + "            shippingCity: document.getElementById('custCity').value,\n"
                + "            paymentMethod: document.getElementById('payMode').value,\n"
                + "            cartItems: cartSpec\n"
                + "        });\n"
                + "        const res = await fetch('/api/orders', { method: 'POST', headers: {'Content-Type':'application/x-www-form-urlencoded'}, body: params.toString() });\n"
                + "        const data = await res.json();\n"
                + "        if (!res.ok) {\n"
                + "            showBanner('cartAlert', data.error, true);\n"
                + "        } else {\n"
                + "            cart = {};\n"
                + "            document.getElementById('checkoutForm').reset();\n"
                + "            showBanner('cartAlert', 'Order ' + data.orderId + ' placed! Stock reserved automatically.', false);\n"
                + "            refreshAll();\n"
                + "        }\n"
                + "    });\n"
                + "\n"
                + "    async function loadOrders() {\n"
                + "        const res = await fetch('/api/orders');\n"
                + "        ordersCache = await res.json();\n"
                + "        document.getElementById('statOrders').innerText = ordersCache.length;\n"
                + "        const activeRev = ordersCache.filter(o => o.status !== 'CANCELLED').reduce((s, o) => s + o.grandTotal, 0);\n"
                + "        document.getElementById('statRevenue').innerText = '₹' + activeRev.toLocaleString('en-IN', {minimumFractionDigits:2});\n"
                + "\n"
                + "        document.getElementById('ordersTableBody').innerHTML = ordersCache.map(o => {\n"
                + "            const itemsDesc = o.items.map(i => i.quantity + 'x ' + i.productName).join(', ');\n"
                + "            const pillCls = o.status === 'DELIVERED' ? 'pill-ok' : (o.status === 'CANCELLED' ? 'pill-out' : 'pill-warn');\n"
                + "            const actions = o.status === 'CANCELLED' ? '<small style=\"color:#64748b\">Stock Restored</small>' :\n"
                + "                '<select onchange=\"updateOrderStatus(\\'' + o.orderId + '\\', this.value)\" style=\"padding:4px 8px; font-size:0.8rem;\">'\n"
                + "                + ['PLACED', 'PACKED', 'SHIPPED', 'DELIVERED', 'CANCELLED'].map(st => '<option value=\"' + st + '\" ' + (o.status === st ? 'selected' : '') + '>' + st + '</option>').join('') + '</select>';\n"
                + "            return '<tr><td><strong>' + o.orderId + '</strong><br><small style=\"color:#64748b\">' + o.createdAt + '</small></td>'\n"
                + "                + '<td>' + o.customerName + '<br><small style=\"color:#64748b\">' + o.shippingCity + '</small></td>'\n"
                + "                + '<td>' + itemsDesc + '</td>'\n"
                + "                + '<td><strong>₹' + o.grandTotal.toLocaleString('en-IN', {minimumFractionDigits:2}) + '</strong></td>'\n"
                + "                + '<td>' + o.paymentMethod + '</td>'\n"
                + "                + '<td><span class=\"pill ' + pillCls + '\">' + o.status + '</span></td>'\n"
                + "                + '<td>' + actions + '</td></tr>';\n"
                + "        }).join('');\n"
                + "    }\n"
                + "\n"
                + "    async function updateOrderStatus(orderId, status) {\n"
                + "        const res = await fetch('/api/orders?orderId=' + encodeURIComponent(orderId) + '&status=' + encodeURIComponent(status), { method: 'PUT' });\n"
                + "        if (res.ok) refreshAll();\n"
                + "    }\n"
                + "\n"
                + "    document.getElementById('productForm').addEventListener('submit', async (e) => {\n"
                + "        e.preventDefault();\n"
                + "        const params = new URLSearchParams({\n"
                + "            sku: document.getElementById('pSku').value,\n"
                + "            name: document.getElementById('pName').value,\n"
                + "            category: document.getElementById('pCat').value,\n"
                + "            price: document.getElementById('pPrice').value,\n"
                + "            discount: document.getElementById('pDisc').value,\n"
                + "            stock: document.getElementById('pStock').value\n"
                + "        });\n"
                + "        const res = await fetch('/api/products', { method: 'POST', headers: {'Content-Type':'application/x-www-form-urlencoded'}, body: params.toString() });\n"
                + "        const data = await res.json();\n"
                + "        showBanner('adminAlert', res.ok ? 'Product ' + data.sku + ' added to catalog!' : data.error, !res.ok);\n"
                + "        if (res.ok) { document.getElementById('productForm').reset(); refreshAll(); }\n"
                + "    });\n"
                + "\n"
                + "    async function restockProduct(sku) {\n"
                + "        await fetch('/api/products?sku=' + encodeURIComponent(sku) + '&add=5', { method: 'PUT' });\n"
                + "        refreshAll();\n"
                + "    }\n"
                + "\n"
                + "    async function deleteProduct(sku) {\n"
                + "        if (!confirm('Delete Product SKU [' + sku + ']?')) return;\n"
                + "        await fetch('/api/products?sku=' + encodeURIComponent(sku), { method: 'DELETE' });\n"
                + "        refreshAll();\n"
                + "    }\n"
                + "\n"
                + "    function showBanner(id, msg, isErr) {\n"
                + "        const el = document.getElementById(id);\n"
                + "        el.innerText = msg;\n"
                + "        el.className = 'alert ' + (isErr ? 'alert-error' : 'alert-success');\n"
                + "        el.style.display = 'block';\n"
                + "        setTimeout(() => el.style.display = 'none', 3500);\n"
                + "    }\n"
                + "\n"
                + "    function exportOrdersCSV() {\n"
                + "        let csv = 'OrderID,Customer,City,Payment,Status,SubtotalINR,GST_18_INR,GrandTotalINR,CreatedAt\\n';\n"
                + "        ordersCache.forEach(o => {\n"
                + "            csv += '\"' + o.orderId + '\",\"' + o.customerName + '\",\"' + o.shippingCity + '\",\"' + o.paymentMethod + '\",\"' + o.status + '\",' + o.subtotal + ',' + o.gst + ',' + o.grandTotal + ',\"' + o.createdAt + '\"\\n';\n"
                + "        });\n"
                + "        const blob = new Blob([csv], { type: 'text/csv' });\n"
                + "        const a = document.createElement('a');\n"
                + "        a.href = URL.createObjectURL(blob);\n"
                + "        a.download = 'ecommerce_orders_report.csv';\n"
                + "        a.click();\n"
                + "    }\n"
                + "    refreshAll();\n"
                + "</script>\n"
                + "</body>\n"
                + "</html>";
        }
    }
}

