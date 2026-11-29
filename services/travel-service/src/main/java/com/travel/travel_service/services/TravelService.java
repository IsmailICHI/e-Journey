package com.travel.travel_service.services;

import java.util.List;
import java.util.Optional;
import java.util.ArrayList;
import java.math.BigDecimal;
import java.time.temporal.ChronoUnit;

import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.stereotype.Service;

import com.travel.travel_service.dto.ItineraryResponse;
import com.travel.travel_service.dto.ItineraryRequest;
import com.travel.travel_service.dto.TravelPageResponse;
import com.travel.travel_service.dto.TravelRequest;
import com.travel.travel_service.dto.TravelResponse;
import com.travel.travel_service.repository.TravelRepository;
import com.travel.travel_service.exceptions.BadRequestException;
import com.travel.travel_service.models.ItineraryEntity;
import com.travel.travel_service.models.TravelEntity;

import org.springframework.transaction.annotation.Transactional;

@Service
public class TravelService {
        private static final int ADMIN_PAGE_SIZE = 5;

        private final TravelRepository travelRepository;
        private final TravelSearchService travelSearchService;
        private final BookingGraphService bookingGraphService;
        private volatile boolean searchIndexInitialized;
        private volatile boolean graphCatalogInitialized;

        public TravelService(
                TravelRepository travelRepository,
                TravelSearchService travelSearchService,
                BookingGraphService bookingGraphService) {
                this.travelRepository = travelRepository;
                this.travelSearchService = travelSearchService;
                this.bookingGraphService = bookingGraphService;
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public Optional<TravelResponse> getTravel(Long id) {
                return travelRepository.findById(id).map(this::toResponse);
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public List<TravelResponse> getAllTravels() {

                return travelRepository.findAll()
                                .stream()
                                .map(this::toResponse)
                                .toList();
        }

        @Transactional(transactionManager = "transactionManager")
        public TravelPageResponse getTravelPage(int page, Long ownerId) {
                Page<TravelEntity> travels = (ownerId == null
                                ? travelRepository.findAllByOrderByTravelIdAsc(
                                                PageRequest.of(Math.max(0, page), ADMIN_PAGE_SIZE, Sort.unsorted()))
                                : travelRepository.findByCreatedByUserIdOrderByTravelIdAsc(ownerId,
                                                PageRequest.of(Math.max(0, page), ADMIN_PAGE_SIZE, Sort.unsorted())));

                boolean backfilledManagerRole = false;
                if (ownerId != null) {
                        for (TravelEntity travel : travels.getContent()) {
                                if (travel.getCreatedByRole() == null) {
                                        travel.setCreatedByRole("TRAVEL_MANAGER");
                                        backfilledManagerRole = true;
                                }
                        }
                        if (backfilledManagerRole) {
                                travelRepository.saveAll(travels.getContent());
                        }
                }

                List<TravelResponse> content = travels.getContent().stream()
                                .map(this::toResponse)
                                .toList();
                return new TravelPageResponse(
                                content,
                                travels.getNumber(),
                                travels.getSize(),
                                travels.getTotalElements(),
                                travels.getTotalPages(),
                                travels.isLast());
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public List<TravelResponse> getAllTravelAnalytics() {
                return travelRepository.findAllByOrderByTravelIdAsc().stream()
                                .map(this::toResponse)
                                .toList();
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public List<TravelResponse> searchTravels(String query, int limit) {
                if (!searchIndexInitialized) {
                        synchronized (this) {
                                if (!searchIndexInitialized) {
                                        travelSearchService.ensureIndex();
                                        travelRepository.findAllByOrderByTravelIdAsc().stream()
                                                        .map(this::toResponse)
                                                        .forEach(travelSearchService::index);
                                        searchIndexInitialized = true;
                                }
                        }
                }
                return travelSearchService.search(query, limit);
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public List<TravelResponse> getRecommendations(Long userId, int limit) {
                if (!graphCatalogInitialized) {
                        synchronized (this) {
                                if (!graphCatalogInitialized) {
                                        travelRepository.findAllByOrderByTravelIdAsc().stream()
                                                        .map(this::toResponse)
                                                        .forEach(bookingGraphService::indexTravel);
                                        graphCatalogInitialized = true;
                                }
                        }
                }
                return bookingGraphService.recommendTravels(userId, limit).stream()
                                .map(this::getTravel)
                                .flatMap(Optional::stream)
                                .toList();
        }

        @Transactional(transactionManager = "transactionManager", readOnly = true)
        public List<TravelResponse> getManagerTravels(Long managerId) {
                return travelRepository.findAllByOrderByTravelIdAsc().stream()
                                .filter(travel -> managerId.equals(travel.getCreatedByUserId()))
                                .map(this::toResponse)
                                .toList();
        }

        private TravelResponse toResponse(TravelEntity travel) {
                List<ItineraryResponse> itinerary = travel.getItinerary()
                                .stream()
                                .map(item -> new ItineraryResponse(
                                                item.getId(),
                                                item.getDayNumber(),
                                                item.getTitle(),
                                                item.getDescription(),
                                                List.copyOf(item.getActivities())))
                                .toList();

                return new TravelResponse(
                                travel.getTravelId(),
                                travel.getTitle(),
                                travel.getCity(),
                                travel.getCountry(),
                                travel.getDescription(),
                                travel.getImageUrl(),
                                travel.getDuration(),
                                List.copyOf(travel.getDestinations()),
                                travel.getStartDate(),
                                travel.getEndDate(),
                                travel.getAccommodation(),
                                travel.getTransportation(),
                                travel.getPaymentMethod(),
                                travel.getPriceMad(),
                                travel.getCreatedByUserId(),
                                travel.getCreatedByRole(),
                                itinerary);
        }

        @Transactional(transactionManager = "transactionManager")
        public TravelResponse createTravel(TravelRequest request, Long creatorId, String creatorRole) {
                TravelEntity travel = new TravelEntity();
                applyRequest(travel, request);
                travel.setCreatedByUserId(creatorId);
                travel.setCreatedByRole(creatorRole);
                TravelResponse created = toResponse(travelRepository.save(travel));
                travelSearchService.index(created);
                bookingGraphService.indexTravel(created);
                return created;
        }

        @Transactional(transactionManager = "transactionManager")
        public Optional<TravelResponse> updateTravel(Long id, TravelRequest request, Long actorId, boolean admin) {
                return travelRepository.findById(id)
                        .filter(travel -> admin || (actorId != null && actorId.equals(travel.getCreatedByUserId())))
                        .map(travel -> {
                        if (!admin && travel.getCreatedByRole() == null) {
                                travel.setCreatedByRole("TRAVEL_MANAGER");
                        }
                        applyRequest(travel, request);
                        TravelResponse updated = toResponse(travelRepository.save(travel));
                        travelSearchService.index(updated);
                        bookingGraphService.indexTravel(updated);
                        return updated;
                });
        }

        @Transactional(transactionManager = "transactionManager")
        public boolean deleteTravel(Long id, Long actorId, boolean admin) {
                TravelEntity travel = travelRepository.findById(id).orElse(null);
                if (travel == null || (!admin && (actorId == null || !actorId.equals(travel.getCreatedByUserId())))) {
                        return false;
                }
                travelRepository.delete(travel);
                travelSearchService.delete(id);
                bookingGraphService.deleteTravel(id);
                return true;
        }

        private void applyRequest(TravelEntity travel, TravelRequest request) {
                if (request.startDate() != null && request.endDate() != null
                                && request.endDate().isBefore(request.startDate())) {
                        throw new BadRequestException("End date (" + request.endDate()
                                        + ") must be on or after start date (" + request.startDate() + ")");
                }
                if (request.startDate() != null && request.endDate() != null && request.duration() != null) {
                        long availableDays = ChronoUnit.DAYS.between(request.startDate(), request.endDate());
                        if (request.duration() > availableDays) {
                                throw new BadRequestException("Duration cannot exceed the " + availableDays
                                                + " days between the start and end dates.");
                        }
                }

                if (request.itinerary() != null) {
                        java.util.Set<Integer> seenDays = new java.util.HashSet<>();
                        for (ItineraryRequest item : request.itinerary()) {
                                if (item.dayNumber() != null && !seenDays.add(item.dayNumber())) {
                                        throw new BadRequestException(
                                                        "Duplicate itinerary day number: Day " + item.dayNumber());
                                }
                        }
                }

                travel.setTitle(request.title() != null ? request.title().trim() : null);
                travel.setCity(request.city() != null ? request.city().trim() : null);
                travel.setCountry(request.country() != null ? request.country().trim() : null);
                travel.setDescription(request.description() != null ? request.description().trim() : null);
                travel.setImageUrl(request.imageUrl() != null ? request.imageUrl().trim() : null);
                travel.setDuration(request.duration());
                travel.setDestinations(request.destinations() == null
                                ? new ArrayList<>()
                                : new ArrayList<>(request.destinations().stream()
                                                .map(String::trim)
                                                .filter(s -> !s.isEmpty())
                                                .toList()));
                travel.setStartDate(request.startDate());
                travel.setEndDate(request.endDate());
                travel.setAccommodation(request.accommodation() != null ? request.accommodation().trim() : null);
                travel.setTransportation(request.transportation() != null ? request.transportation().trim() : null);
                travel.setPaymentMethod(request.paymentMethod());
                travel.setPriceMad(request.priceMad());
                travel.getItinerary().clear();

                if (request.itinerary() != null) {
                        request.itinerary().stream()
                                        .map(this::toEntity)
                                        .forEach(item -> {
                                                item.setTravel(travel);
                                                travel.getItinerary().add(item);
                                        });
                }
        }

        private ItineraryEntity toEntity(ItineraryRequest request) {
                return ItineraryEntity.builder()
                                .dayNumber(request.dayNumber())
                                .title(request.title())
                                .description(request.description())
                                .activities(request.activities() == null
                                                ? new ArrayList<>()
                                                : new ArrayList<>(request.activities()))
                                .build();
        }
}
