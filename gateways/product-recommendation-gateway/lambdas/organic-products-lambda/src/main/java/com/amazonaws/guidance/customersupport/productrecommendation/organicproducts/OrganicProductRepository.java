package com.amazonaws.guidance.customersupport.productrecommendation.organicproducts;

import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Sample organic product catalogue and the queries the gateway tools expose over it.
 *
 * <p>The dataset is static demo data, so it lives in memory rather than in a database.
 */
public final class OrganicProductRepository {

  /** Number of rows returned when the caller does not ask for a limit. */
  public static final int DEFAULT_LIMIT = 10;

  /** Ceiling applied to any caller supplied limit. */
  public static final int MAX_LIMIT = 50;

  /** Highest rated first, breaking ties on the number of reviews. */
  private static final Comparator<OrganicProduct> BY_RATING =
      Comparator.comparingDouble(OrganicProduct::rating).reversed()
          .thenComparing(Comparator.comparingInt(OrganicProduct::reviewCount).reversed());

  /** Best selling first, breaking ties on rating. */
  private static final Comparator<OrganicProduct> BY_UNITS_SOLD =
      Comparator.comparingInt(OrganicProduct::unitsSold).reversed()
          .thenComparing(Comparator.comparingDouble(OrganicProduct::rating).reversed());

  /** Highest blended popularity score first. */
  private static final Comparator<OrganicProduct> BY_POPULARITY =
      Comparator.comparingDouble(OrganicProduct::popularityScore).reversed();

  private static final List<OrganicProduct> CATALOGUE = List.of(
      // Smartphones
      OrganicProduct.of("op001", "Nova 5G Smartphone",
          "Premium 5G smartphone with advanced AI camera and long battery life",
          "smartphone", 4.8, 3200, 899.99, 15000, 120, "yes"),
      OrganicProduct.of("op002", "Galaxy Ultra",
          "Flagship smartphone with stunning AMOLED display",
          "smartphone", 4.7, 2800, 1099.99, 12000, 85, "yes"),
      OrganicProduct.of("op003", "Pixel Pro",
          "Pure Android experience with exceptional camera quality",
          "smartphone", 4.6, 2100, 799.99, 18000, 150, "yes"),
      OrganicProduct.of("op004", "Zenith Phone Plus",
          "Budget-friendly smartphone with premium features",
          "smartphone", 4.4, 1500, 499.99, 25000, 200, "yes"),
      OrganicProduct.of("op005", "Swift 5G",
          "Fast and reliable 5G smartphone",
          "smartphone", 4.3, 900, 599.99, 8000, 0, "no"),

      // Laptops
      OrganicProduct.of("op006", "ProMax Laptop",
          "High-performance laptop for professionals and creators",
          "laptop", 4.9, 4500, 1899.99, 10000, 75, "yes"),
      OrganicProduct.of("op007", "UltraBook Air",
          "Lightweight laptop with all-day battery life",
          "laptop", 4.7, 3200, 1499.99, 14000, 100, "yes"),
      OrganicProduct.of("op008", "WorkStation Elite",
          "Powerful workstation for video editing and 3D work",
          "laptop", 4.6, 2100, 1699.99, 7000, 45, "yes"),
      OrganicProduct.of("op009", "EcoBook Pro",
          "Sustainable laptop with great performance",
          "laptop", 4.5, 1800, 999.99, 12000, 90, "yes"),
      OrganicProduct.of("op010", "StudentBook",
          "Affordable laptop for students",
          "laptop", 4.2, 1200, 699.99, 20000, 0, "no"),

      // Smartwatches
      OrganicProduct.of("op011", "VitaFit Smartwatch",
          "Advanced fitness tracking with heart rate monitoring",
          "smartwatch", 4.7, 3800, 349.99, 22000, 180, "yes"),
      OrganicProduct.of("op012", "HealthTrack Elite",
          "Medical-grade health monitoring smartwatch",
          "smartwatch", 4.6, 2500, 399.99, 15000, 120, "yes"),
      OrganicProduct.of("op013", "ActiveLife Pro",
          "Sports-focused smartwatch with GPS and maps",
          "smartwatch", 4.5, 2000, 279.99, 18000, 150, "yes"),
      OrganicProduct.of("op014", "TimeSync Plus",
          "Stylish smartwatch with smart notifications",
          "smartwatch", 4.3, 1400, 199.99, 28000, 250, "yes"),
      OrganicProduct.of("op015", "FitBand Pro",
          "Compact fitness tracker",
          "smartwatch", 4.1, 800, 149.99, 12000, 0, "no"),

      // Speakers
      OrganicProduct.of("op016", "SonicWave Bluetooth Speaker",
          "Premium wireless speaker with 360° sound",
          "speaker", 4.8, 5200, 249.99, 30000, 200, "yes"),
      OrganicProduct.of("op017", "BassBoost Max",
          "Powerful speaker with deep bass and clear highs",
          "speaker", 4.6, 3500, 199.99, 25000, 180, "yes"),
      OrganicProduct.of("op018", "PortableSound Ultra",
          "Waterproof portable speaker for outdoor use",
          "speaker", 4.5, 2800, 149.99, 35000, 300, "yes"),
      OrganicProduct.of("op019", "EchoBox Smart",
          "Smart speaker with voice assistant integration",
          "speaker", 4.4, 2100, 99.99, 40000, 350, "yes"),
      OrganicProduct.of("op020", "MiniSound",
          "Compact portable speaker",
          "speaker", 4.0, 1200, 59.99, 15000, 0, "no"),

      // Headphones
      OrganicProduct.of("op021", "ZenSound Wireless Headphones",
          "Premium noise-canceling headphones with superior sound",
          "headphones", 4.9, 6200, 349.99, 28000, 150, "yes"),
      OrganicProduct.of("op022", "AudioPro Max",
          "Studio-quality wireless headphones for audiophiles",
          "headphones", 4.7, 4100, 299.99, 22000, 120, "yes"),
      OrganicProduct.of("op023", "SoundWave Elite",
          "Active noise cancellation with comfort fit",
          "headphones", 4.6, 3200, 249.99, 32000, 200, "yes"),
      OrganicProduct.of("op024", "BudsPro Plus",
          "Comfortable wireless earbuds with long battery",
          "headphones", 4.5, 2500, 149.99, 45000, 400, "yes"),
      OrganicProduct.of("op025", "EarFit",
          "Budget-friendly wireless earbuds",
          "headphones", 4.2, 1500, 79.99, 18000, 0, "no"));

  private OrganicProductRepository() {
  }

  /** Returns the highest rated products, then those with the most reviews. */
  public static List<OrganicProduct> topRated(OrganicProductFilters filters) {
    return query(filters, BY_RATING);
  }

  /** Returns the products with the most units sold, then the best rated. */
  public static List<OrganicProduct> bestSellers(OrganicProductFilters filters) {
    return query(filters, BY_UNITS_SOLD);
  }

  /** Returns the products with the highest blended popularity score. */
  public static List<OrganicProduct> mostPopular(OrganicProductFilters filters) {
    return query(filters, BY_POPULARITY);
  }

  private static List<OrganicProduct> query(
      OrganicProductFilters filters, Comparator<OrganicProduct> order) {
    Stream<OrganicProduct> products = CATALOGUE.stream();

    if (filters.category() != null) {
      products = products.filter(product -> product.category().equals(filters.category()));
    }
    if (!filters.includeOutOfStock()) {
      products = products.filter(OrganicProduct::isInStock);
    }

    products = products.sorted(order);

    if (filters.limit() >= 0) {
      products = products.limit(filters.limit());
    }

    return products.toList();
  }
}
