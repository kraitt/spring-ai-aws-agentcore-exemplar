package com.amazonaws.guidance.customersupport.productrecommendation.sponsoredproducts;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;
import java.util.stream.Stream;

/**
 * Sample sponsored product catalogue and the queries the gateway tools expose over it.
 *
 * <p>The dataset is static demo data, so it lives in memory rather than in a database.
 */
public final class SponsoredProductRepository {

  /** Number of rows returned when the caller does not ask for a limit. */
  public static final int DEFAULT_LIMIT = 10;

  /** Ceiling applied to any caller supplied limit. */
  public static final int MAX_LIMIT = 50;

  /** Highest rated first, breaking ties on the number of reviews. */
  private static final Comparator<SponsoredProduct> BY_RATING =
      Comparator.comparingDouble(SponsoredProduct::rating).reversed()
          .thenComparing(Comparator.comparingInt(SponsoredProduct::reviewCount).reversed());

  /** Best paid placement first - priority ascends - breaking ties on rating. */
  private static final Comparator<SponsoredProduct> BY_PRIORITY =
      Comparator.comparingInt(SponsoredProduct::priority)
          .thenComparing(Comparator.comparingDouble(SponsoredProduct::rating).reversed());

  private static final List<SponsoredProduct> CATALOGUE = List.of(
      // Smartphones
      new SponsoredProduct("sp001", "Nova 5G Smartphone",
          "Premium 5G smartphone with advanced AI camera",
          "smartphone", 4.8, 2500, 899.99, "TechCorp", 1, "platinum"),
      new SponsoredProduct("sp002", "Galaxy Pro Max",
          "Flagship smartphone with stunning display",
          "smartphone", 4.7, 1800, 1099.99, "InnovateTech", 3, "gold"),
      new SponsoredProduct("sp003", "Pixel Ultra",
          "Pure Android experience with best-in-class camera",
          "smartphone", 4.6, 1500, 799.99, "FutureTech", 5, "silver"),
      new SponsoredProduct("sp004", "Zenith Phone",
          "Budget-friendly smartphone with premium features",
          "smartphone", 4.3, 900, 499.99, "SmartDevices", 8, "bronze"),

      // Laptops
      new SponsoredProduct("sp005", "ProMax Laptop",
          "High-performance laptop for professionals",
          "laptop", 4.9, 3200, 1899.99, "TechCorp", 1, "platinum"),
      new SponsoredProduct("sp006", "UltraBook Elite",
          "Lightweight laptop with all-day battery",
          "laptop", 4.7, 2100, 1499.99, "EliteElectronics", 2, "gold"),
      new SponsoredProduct("sp007", "WorkStation Pro",
          "Powerful workstation for creators",
          "laptop", 4.6, 1600, 1699.99, "InnovateTech", 4, "silver"),
      new SponsoredProduct("sp008", "EcoBook",
          "Sustainable laptop with great performance",
          "laptop", 4.4, 1100, 999.99, "FutureTech", 7, "bronze"),

      // Smartwatches
      new SponsoredProduct("sp009", "VitaFit Smartwatch",
          "Advanced fitness tracking smartwatch",
          "smartwatch", 4.7, 2800, 349.99, "SmartDevices", 2, "platinum"),
      new SponsoredProduct("sp010", "HealthTrack Pro",
          "Medical-grade health monitoring watch",
          "smartwatch", 4.6, 1900, 399.99, "TechCorp", 3, "gold"),
      new SponsoredProduct("sp011", "ActiveLife Watch",
          "Sports-focused smartwatch with GPS",
          "smartwatch", 4.5, 1400, 279.99, "EliteElectronics", 6, "silver"),
      new SponsoredProduct("sp012", "TimeSync",
          "Stylish smartwatch with smart features",
          "smartwatch", 4.2, 800, 199.99, "InnovateTech", 9, "bronze"),

      // Speakers
      new SponsoredProduct("sp013", "SonicWave Bluetooth Speaker",
          "Premium wireless speaker with 360° sound",
          "speaker", 4.8, 3500, 249.99, "EliteElectronics", 1, "platinum"),
      new SponsoredProduct("sp014", "BassBoost Pro",
          "Powerful speaker with deep bass",
          "speaker", 4.6, 2200, 199.99, "FutureTech", 4, "gold"),
      new SponsoredProduct("sp015", "PortableSound Max",
          "Waterproof portable speaker",
          "speaker", 4.5, 1700, 149.99, "SmartDevices", 5, "silver"),
      new SponsoredProduct("sp016", "EchoBox",
          "Smart speaker with voice assistant",
          "speaker", 4.3, 1200, 99.99, "TechCorp", 8, "bronze"),

      // Headphones
      new SponsoredProduct("sp017", "ZenSound Wireless Headphones",
          "Premium noise-canceling headphones",
          "headphones", 4.9, 4200, 349.99, "InnovateTech", 1, "platinum"),
      new SponsoredProduct("sp018", "AudioPro Elite",
          "Studio-quality wireless headphones",
          "headphones", 4.7, 2900, 299.99, "TechCorp", 2, "gold"),
      new SponsoredProduct("sp019", "SoundWave Pro",
          "Active noise cancellation headphones",
          "headphones", 4.6, 2100, 249.99, "EliteElectronics", 6, "silver"),
      new SponsoredProduct("sp020", "BudsPro",
          "Comfortable wireless earbuds",
          "headphones", 4.4, 1500, 149.99, "FutureTech", 7, "bronze"));

  private SponsoredProductRepository() {
  }

  /** Returns the highest rated products, optionally narrowed to one category. */
  public static List<SponsoredProduct> topRated(SponsoredProductFilters filters) {
    return query(matchingCategory(filters.category()), BY_RATING, filters.limit());
  }

  /** Returns the best placed products, optionally narrowed to one category. */
  public static List<SponsoredProduct> highestPriority(SponsoredProductFilters filters) {
    return query(matchingCategory(filters.category()), BY_PRIORITY, filters.limit());
  }

  /**
   * Returns the best placed products within a single sponsor tier. This tool filters on tier
   * alone; any category argument is ignored.
   */
  public static List<SponsoredProduct> byTier(SponsoredProductFilters filters) {
    return query(matchingTier(filters.sponsorTier()), BY_PRIORITY, filters.limit());
  }

  private static Predicate<SponsoredProduct> matchingCategory(String category) {
    return category == null ? product -> true : product -> product.category().equals(category);
  }

  private static Predicate<SponsoredProduct> matchingTier(String sponsorTier) {
    return product -> product.sponsorTier().equals(sponsorTier);
  }

  private static List<SponsoredProduct> query(
      Predicate<SponsoredProduct> filter, Comparator<SponsoredProduct> order, int limit) {
    Stream<SponsoredProduct> products = CATALOGUE.stream().filter(filter).sorted(order);

    if (limit >= 0) {
      products = products.limit(limit);
    }

    return products.toList();
  }
}
