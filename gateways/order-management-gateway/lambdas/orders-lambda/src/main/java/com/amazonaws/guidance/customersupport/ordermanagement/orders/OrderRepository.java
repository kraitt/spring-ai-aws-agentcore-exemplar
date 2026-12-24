package com.amazonaws.guidance.customersupport.ordermanagement.orders;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Sample orders data and the queries the gateway tools expose over it.
 *
 * <p>The dataset is static demo data, so it lives in memory rather than in a database.
 */
public final class OrderRepository {

  /** Default number of rows returned when the caller does not ask for a limit. */
  public static final int DEFAULT_LIMIT = 50;

  private static final List<Order> ORDERS_DATA = List.of(
      new Order("o001", "cust001", "prod001", "zensound wireless headphones",
          "delivered", "delivered", "not returned", "10/25/24 10:00", "10/30/24 12:00"),
      new Order("o002", "cust002", "prod002", "vitafit smartwatch",
          "shipped", "in transit", "not returned", "10/28/24 14:00", "11/3/24 16:00"),
      new Order("o003", "cust003", "prod003", "promax laptop",
          "delivered", "delivered", "returned", "10/20/24 9:30", "10/25/24 18:00"),
      new Order("o004", "cust004", "prod004", "sonicwave bluetooth speaker",
          "processing", "not shipped", "not returned", "11/1/24 15:45", "n/a"),
      new Order("o005", "cust001", "prod005", "nova 5g smartphone",
          "cancelled", "n/a", "not returned", "11/2/24 11:20", "n/a"),
      new Order("o006", "cust003", "prod002", "vitafit smartwatch",
          "delivered", "delivered", "not returned", "10/17/24 13:45", "10/22/24 11:30"),
      new Order("o007", "cust004", "prod001", "zensound wireless headphones",
          "shipped", "in transit", "not returned", "10/12/24 9:15", "10/18/24 14:50"),
      new Order("o008", "cust005", "prod003", "promax laptop",
          "delivered", "delivered", "returned", "9/15/24 10:20", "9/20/24 17:25"),
      new Order("o009", "cust002", "prod004", "sonicwave bluetooth speaker",
          "processing", "not shipped", "not returned", "10/23/24 16:40", "n/a"),
      new Order("o010", "cust001", "prod002", "vitafit smartwatch",
          "delivered", "delivered", "not returned", "10/7/24 8:30", "10/11/24 13:20"));

  private OrderRepository() {
  }

  /** Returns the order rows matching every supplied filter, capped at the filter's limit. */
  public static List<Order> query(OrderFilters filters) {
    Stream<Order> orders = ORDERS_DATA.stream();

    if (filters.customerId() != null) {
      orders = orders.filter(order -> order.customerId().equals(filters.customerId()));
    }
    if (filters.orderId() != null) {
      orders = orders.filter(order -> order.orderId().equals(filters.orderId()));
    }
    if (filters.orderStatus() != null) {
      orders = orders.filter(order -> order.orderStatus().equals(filters.orderStatus()));
    }
    if (filters.shippingStatus() != null) {
      orders = orders.filter(order -> order.shippingStatus().equals(filters.shippingStatus()));
    }
    if (filters.returnStatus() != null) {
      orders = orders.filter(
          order -> order.returnExchangeStatus().equals(filters.returnStatus()));
    }
    if (filters.limit() >= 0) {
      orders = orders.limit(filters.limit());
    }

    return orders.toList();
  }

  /** Returns per-status order totals, most populated status first. */
  public static List<StatusSummary> summary() {
    return ORDERS_DATA.stream()
        .collect(Collectors.groupingBy(Order::orderStatus, Collectors.counting()))
        .entrySet().stream()
        .map(entry -> new StatusSummary(entry.getKey(), entry.getValue()))
        .sorted(Comparator.comparingLong(StatusSummary::totalOrders).reversed()
            .thenComparing(StatusSummary::orderStatus))
        .toList();
  }
}
