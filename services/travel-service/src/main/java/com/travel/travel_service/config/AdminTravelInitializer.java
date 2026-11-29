package com.travel.travel_service.config;

import com.travel.travel_service.models.ItineraryEntity;
import com.travel.travel_service.models.TravelEntity;
import com.travel.travel_service.repository.TravelRepository;
import java.math.BigDecimal;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.CommandLineRunner;
import org.springframework.stereotype.Component;

@Component
public class AdminTravelInitializer implements CommandLineRunner {
    private static final Logger logger = LoggerFactory.getLogger(AdminTravelInitializer.class);
    private final TravelRepository travelRepository;

    public AdminTravelInitializer(TravelRepository travelRepository) {
        this.travelRepository = travelRepository;
    }

    @Override
    public void run(String... args) {
        LocalDate firstStart = LocalDate.now().plusMonths(2);
        List<TravelEntity> seedTravels = List.of(
                travel("Atlas Adventure", "Marrakech", "Morocco",
                        "Explore historic Marrakech and the Atlas foothills on a guided week-long journey.",
                        "https://images.unsplash.com/photo-1539020140153-e479b8c22e70",
                        7, List.of("Marrakech", "Atlas Mountains"), firstStart, "Riad stay", "Private minibus",
                        "PayPal", "8490.00", List.of("Explore the old medina", "Visit an Atlas village")),
                travel("Sahara Discovery", "Merzouga", "Morocco",
                        "Discover Saharan dunes, local culture, and a desert camp beneath the stars.",
                        "https://images.unsplash.com/photo-1509316785289-025f5b846b35",
                        5, List.of("Merzouga", "Erfoud"), firstStart.plusDays(14), "Desert camp", "4x4 vehicle",
                        "Stripe", "7290.00", List.of("Sunset camel ride", "Visit a local oasis")),
                travel("Coastal Escape", "Essaouira", "Morocco",
                        "Enjoy Atlantic coast walks, fresh seafood, and the relaxed old town of Essaouira.",
                        "https://images.unsplash.com/photo-1519046904884-53103b34b206",
                        4, List.of("Essaouira", "Safi"), firstStart.plusDays(28), "Boutique hotel", "Air-conditioned coach",
                        "PayPal", "5190.00", List.of("Walk the historic ramparts", "Take a coastal cooking class")));

        int created = 0;
        for (TravelEntity seed : seedTravels) {
            if (travelRepository.existsByTitle(seed.getTitle())) {
                continue;
            }
            seed.getItinerary().forEach(item -> item.setTravel(seed));
            travelRepository.save(seed);
            created++;
        }
        if (created > 0) {
            logger.info("Initialized {} admin-owned travel listings", created);
        }
    }

    private TravelEntity travel(
            String title,
            String city,
            String country,
            String description,
            String imageUrl,
            int duration,
            List<String> destinations,
            LocalDate startDate,
            String accommodation,
            String transportation,
            String paymentMethod,
            String priceMad,
            List<String> activities) {
        LocalDate endDate = startDate.plusDays(duration - 1L);
        ItineraryEntity itinerary = ItineraryEntity.builder()
                .dayNumber(1)
                .title("Highlights")
                .description("A sample of the experiences included in this journey.")
                .activities(new ArrayList<>(activities))
                .build();

        return TravelEntity.builder()
                .title(title)
                .city(city)
                .country(country)
                .description(description)
                .imageUrl(imageUrl)
                .duration(duration)
                .destinations(new ArrayList<>(destinations))
                .startDate(startDate)
                .endDate(endDate)
                .accommodation(accommodation)
                .transportation(transportation)
                .paymentMethod(paymentMethod)
                .priceMad(new BigDecimal(priceMad))
                .createdByUserId(null)
                .createdByRole("ADMIN")
                .itinerary(new ArrayList<>(List.of(itinerary)))
                .build();
    }
}
