package com.travel.travel_service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.travel.travel_service.dto.ItineraryRequest;
import com.travel.travel_service.dto.TravelRequest;
import com.travel.travel_service.repository.TravelRepository;
import com.travel.travel_service.services.TravelService;
import com.travel.travel_service.services.TravelSearchService;
import com.travel.travel_service.services.BookingGraphService;
import org.springframework.data.neo4j.core.transaction.Neo4jTransactionManager;
import java.time.LocalDate;
import java.math.BigDecimal;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.security.test.context.support.WithMockUser;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.RequestPostProcessor;
import org.springframework.web.context.WebApplicationContext;
import org.springframework.http.MediaType;
import org.junit.jupiter.api.BeforeEach;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

import static org.springframework.security.test.web.servlet.setup.SecurityMockMvcConfigurers.springSecurity;
import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

@SpringBootTest
@ActiveProfiles("test")
class TravelServiceApplicationTests {

	@Autowired
	private TravelService travelService;

	@Autowired
	private ObjectMapper objectMapper;

	@Autowired
	private WebApplicationContext context;

	@Autowired
	private TravelRepository travelRepository;

	@Autowired
	private Neo4jTransactionManager neo4jTransactionManager;

	@MockBean
	private TravelSearchService travelSearchService;

	@MockBean
	private BookingGraphService bookingGraphService;

	private MockMvc mockMvc;

	@BeforeEach
	void setUp() {
		mockMvc = MockMvcBuilders.webAppContextSetup(context)
				.apply(springSecurity())
				.build();
	}

	@Test
	void travelResponseSerializesActivitiesAfterServiceTransactionEnds() throws Exception {
		LocalDate startDate = LocalDate.now().plusDays(10);
		TravelRequest request = new TravelRequest(
				"Paris trip", "Paris", "France", "Landmarks", null, 3,
				List.of("Eiffel Tower"), startDate, startDate.plusDays(2),
				"City hotel", "Metro", "Stripe", new BigDecimal("1200.00"),
				List.of(new ItineraryRequest(1, "City highlights", "Visit the tower",
						List.of("Eiffel Tower"))));
		var created = travelService.createTravel(request, 42L, "ADMIN");
		var travel = travelService.getTravel(created.travelId()).orElseThrow();

		String json = objectMapper.writeValueAsString(travel);

		assertThat(json).contains("Eiffel Tower");
	}

	@Test
	void configuresDedicatedNeo4jTransactionManager() {
		assertThat(neo4jTransactionManager).isNotNull();
	}

	@Test
	void adminTravelEndpointsRequireAdministratorRole() throws Exception {
		mockMvc.perform(get("/api/v1/admin/travels"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(post("/api/v1/admin/travels")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.put("/api/v1/admin/travels/1")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.delete("/api/v1/admin/travels/1"))
				.andExpect(status().isUnauthorized());
		mockMvc.perform(get("/api/v1/admin/travels")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
						.jwt().jwt(jwt -> jwt.claim("role", "USER"))))
				.andExpect(status().isForbidden());
		mockMvc.perform(post("/api/v1/admin/travels")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
						.jwt().jwt(jwt -> jwt.claim("role", "USER")))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.put("/api/v1/admin/travels/1")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
						.jwt().jwt(jwt -> jwt.claim("role", "USER")))
				.contentType(MediaType.APPLICATION_JSON)
				.content("{}"))
				.andExpect(status().isForbidden());
		mockMvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders
				.delete("/api/v1/admin/travels/1")
				.with(org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors
						.jwt().jwt(jwt -> jwt.claim("role", "USER"))))
				.andExpect(status().isForbidden());
	}

	@Test
	@WithMockUser(roles = "ADMIN")
	void travelCrudReplacesAndCascadesItineraryAndDestinations() {
		TravelRequest request = new TravelRequest(
				"Coastal escape", "Essaouira", "Morocco", "Atlantic coast", null, 4,
				List.of("Sidi Kaouki"),
				java.time.LocalDate.parse("2026-11-01"),
				java.time.LocalDate.parse("2026-11-04"),
				"Medina riad", "Train and taxi", "Stripe",
				new BigDecimal("2500.00"),
				List.of(new ItineraryRequest(1, "Arrival", "Explore the medina", List.of("Harbor walk"))));

		var created = travelService.createTravel(request, 42L, "ADMIN");
		assertThat(created.travelId()).isNotNull();
		assertThat(created.itinerary()).hasSize(1);

		TravelRequest update = new TravelRequest(
				"Updated coastal escape", "Essaouira", "Morocco", "Updated details", null, 3,
				List.of("Taghazout"), null, null, "Ocean hotel", "Bus", "PayPal",
				new BigDecimal("3000.00"),
				List.of(new ItineraryRequest(1, "Surf", "Surf lesson", List.of("Morning surf"))));
		var updated = travelService.updateTravel(created.travelId(), update, 42L, true).orElseThrow();
		assertThat(updated.title()).isEqualTo("Updated coastal escape");
		assertThat(updated.paymentMethod()).isEqualTo("PayPal");
		assertThat(updated.destinations()).containsExactly("Taghazout");
		assertThat(updated.itinerary()).hasSize(1);
		assertThat(updated.itinerary().getFirst().activities()).containsExactly("Morning surf");

		assertThat(travelService.deleteTravel(created.travelId(), 42L, true)).isTrue();
		assertThat(travelRepository.findById(created.travelId())).isEmpty();
	}

	@Test
	void invalidTravelCreationReturnsSpecifiedBadRequestWithValidationErrors() throws Exception {
		mockMvc.perform(post("/api/v1/admin/travels")
				.with(adminJwt())
				.contentType(MediaType.APPLICATION_JSON)
				.content(
						"{\"title\":\"\",\"city\":\"\",\"country\":\"\",\"duration\":0,\"paymentMethod\":\"Bitcoin\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
						.value(400))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error")
						.value("Bad Request"))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.title").exists())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.city").exists())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.duration").exists())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.paymentMethod").exists());
	}

	@Test
	void invalidDateRangeReturnsSpecifiedBadRequest() throws Exception {
		LocalDate startDate = LocalDate.now().plusDays(10);
		LocalDate endDate = LocalDate.now().plusDays(1);
		mockMvc.perform(post("/api/v1/admin/travels")
				.with(adminJwt())
				.contentType(MediaType.APPLICATION_JSON)
				.content(
						"{\"title\":\"Test trip\",\"city\":\"Rabat\",\"country\":\"Morocco\",\"duration\":3,\"paymentMethod\":\"Stripe\",\"priceMad\":2500,\"startDate\":\""
								+ startDate + "\",\"endDate\":\"" + endDate
								+ "\",\"accommodation\":\"Hotel\",\"transportation\":\"Bus\"}"))
				// .content("{\"title\":\"Test
				// trip\",\"city\":\"Rabat\",\"country\":\"Morocco\",\"duration\":3,\"paymentMethod\":\"Stripe\",\"startDate\":\"2026-12-10\",\"endDate\":\"2026-12-01\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
						.value(400))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error")
						.value("Bad Request"))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message",
						org.hamcrest.Matchers.containsString("End date")));
	}

	@Test
	void rejectsTravelDatesThatAreNotAfterToday() throws Exception {
		LocalDate today = LocalDate.now();
		LocalDate tomorrow = today.plusDays(1);

		mockMvc.perform(post("/api/v1/admin/travels")
				.with(adminJwt())
				.contentType(MediaType.APPLICATION_JSON)
				.content(validTravelJson(today, tomorrow)))
				.andExpect(status().isBadRequest())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.startDate").exists());

		mockMvc.perform(post("/api/v1/admin/travels")
				.with(adminJwt())
				.contentType(MediaType.APPLICATION_JSON)
				.content(validTravelJson(tomorrow, today)))
				.andExpect(status().isBadRequest())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers
						.jsonPath("$.validationErrors.endDate").exists());
	}

	private String validTravelJson(LocalDate startDate, LocalDate endDate) {
		return "{\"title\":\"Future trip\",\"city\":\"Rabat\",\"country\":\"Morocco\","
				+ "\"duration\":3,\"paymentMethod\":\"Stripe\",\"priceMad\":2500,\"startDate\":\"" + startDate
				+ "\",\"endDate\":\"" + endDate
				+ "\",\"accommodation\":\"Hotel\",\"transportation\":\"Bus\"}";
	}

	private RequestPostProcessor adminJwt() {
		return org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.jwt()
				.jwt(jwt -> jwt.claim("role", "ADMIN").claim("userId", 42L))
				.authorities(new org.springframework.security.core.authority.SimpleGrantedAuthority("ROLE_ADMIN"));
	}

	@Test
	void getNonExistentTravelReturnsSpecifiedNotFound() throws Exception {
		mockMvc.perform(get("/api/v1/admin/travels/999999").with(adminJwt()))
				.andExpect(status().isNotFound())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.status")
						.value(404))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.error")
						.value("Not Found"))
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath("$.message")
						.value("The requested travel resource was not found."));
	}

}
