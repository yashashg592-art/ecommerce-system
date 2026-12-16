FROM eclipse-temurin:17-jdk-alpine
WORKDIR /app
COPY Product.java OrderLineItem.java CustomerOrder.java ECommerceWebApp.java ./
RUN javac Product.java OrderLineItem.java CustomerOrder.java ECommerceWebApp.java
EXPOSE 8080
CMD ["java", "ECommerceWebApp"]
