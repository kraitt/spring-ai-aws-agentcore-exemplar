package com.amazonaws.guidance.customersupport.ordermanagement.inventory;

import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.stream.Collectors;
import java.util.stream.Stream;

/**
 * Sample inventory data and the queries the gateway tools expose over it.
 *
 * <p>The dataset is static demo data, so it lives in memory rather than in a database.
 */
public final class InventoryRepository {

  /** Default number of rows returned when the caller does not ask for a limit. */
  public static final int DEFAULT_LIMIT = 50;

  private static final List<InventoryItem> INVENTORY_DATA = List.of(
      new InventoryItem("p001", "zensound wireless headphones", "headphones", 150, "yes", 50, 100, "10/1/24"),
      new InventoryItem("p002", "vitafit smartwatch", "watch", 75, "yes", 30, 50, "10/5/24"),
      new InventoryItem("p004", "sonicwave bluetooth speaker", "speaker", 200, "yes", 70, 100, "9/25/24"),
      new InventoryItem("p006", "soundsphere pro headphones", "headphones", 180, "yes", 60, 100, "9/20/24"),
      new InventoryItem("p007", "trackmaster smartwatch", "watch", 40, "yes", 25, 50, "10/3/24"),
      new InventoryItem("p008", "thunderbolt speaker", "speaker", 300, "yes", 100, 150, "9/15/24"),
      new InventoryItem("p003", "promax laptop", "computer", 0, "no", 50, 30, "10/2/24"),
      new InventoryItem("p009", "ultrabook pro laptop", "computer", 15, "yes", 8, 20, "10/6/24"),
      new InventoryItem("p010", "gigabook gaming laptop", "computer", 0, "no", 5, 15, "9/29/24"),
      new InventoryItem("p011", "flextab convertible laptop", "computer", 25, "yes", 10, 20, "10/4/24"),
      new InventoryItem("p005", "nova 5g smartphone", "phone", 50, "yes", 20, 30, "10/8/24"),
      new InventoryItem("p012", "alpha one 5g", "phone", 30, "yes", 15, 25, "10/10/24"),
      new InventoryItem("p013", "eclipse x smartphone", "phone", 60, "yes", 25, 40, "10/3/24"),
      new InventoryItem("p014", "infinity ultra 5g", "phone", 45, "yes", 20, 30, "9/28/24"),
      new InventoryItem("p015", "apple watch", "watch", 45, "yes", 20, 30, "9/28/24"));

  private InventoryRepository() {
  }

  /** Returns the inventory rows matching every supplied filter, capped at the filter's limit. */
  public static List<InventoryItem> query(InventoryFilters filters) {
    Stream<InventoryItem> items = INVENTORY_DATA.stream();

    if (filters.productId() != null) {
      items = items.filter(item -> item.productId().equals(filters.productId()));
    }
    if (filters.productName() != null) {
      String needle = filters.productName().toLowerCase(Locale.ROOT);
      items = items.filter(item -> item.productName().toLowerCase(Locale.ROOT).contains(needle));
    }
    if (filters.category() != null) {
      items = items.filter(item -> item.category().equals(filters.category()));
    }
    if (filters.inStock() != null) {
      String wanted = filters.inStock() ? "yes" : "no";
      items = items.filter(item -> item.inStock().equals(wanted));
    }
    if (Boolean.TRUE.equals(filters.lowStock())) {
      items = items.filter(InventoryItem::isLowStock);
    }
    if (filters.limit() >= 0) {
      items = items.limit(filters.limit());
    }

    return items.toList();
  }

  /** Returns per-category totals, most populated category first. */
  public static List<CategorySummary> summary() {
    return INVENTORY_DATA.stream()
        .collect(Collectors.groupingBy(InventoryItem::category, Collectors.toList()))
        .entrySet().stream()
        .map(entry -> new CategorySummary(
            entry.getKey(),
            entry.getValue().size(),
            entry.getValue().stream().filter(item -> "yes".equals(item.inStock())).count()))
        .sorted(Comparator.comparingLong(CategorySummary::totalItems).reversed()
            .thenComparing(CategorySummary::category))
        .toList();
  }
}
