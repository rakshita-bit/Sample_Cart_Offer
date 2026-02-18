package com.springboot;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.springboot.controller.OfferRequest;
import com.springboot.controller.SegmentResponse;
import org.junit.*;
import org.junit.runner.RunWith;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.junit4.SpringRunner;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetSocketAddress;
import java.net.URL;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpExchange;

@RunWith(SpringRunner.class)
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.DEFINED_PORT)
@TestPropertySource(properties = "server.port=9001")
public class CartOfferApplicationTests {

	private static HttpServer stubServer;
	private static final ConcurrentMap<Integer, String> segmentForUser = new ConcurrentHashMap<>();

	@BeforeClass
	public static void startStubServer() throws Exception {
		// start a simple HTTP server on port 1080 to mock user segment service
		stubServer = HttpServer.create(new InetSocketAddress(1080), 0);
		stubServer.createContext("/api/v1/user_segment", (HttpExchange exchange) -> {
			String query = exchange.getRequestURI().getQuery();
			int userId = 0;
			if (query != null && query.contains("user_id=")) {
				String[] parts = query.split("user_id=");
				try { userId = Integer.parseInt(parts[1]); } catch (Exception ignored) {}
			}
			String seg = segmentForUser.getOrDefault(userId, "p1");
			SegmentResponse segResp = new SegmentResponse();
			segResp.setSegment(seg);
			String resp = new ObjectMapper().writeValueAsString(segResp);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, resp.getBytes().length);
			OutputStream os = exchange.getResponseBody();
			os.write(resp.getBytes());
			os.close();
		});
		stubServer.start();
	}

	@AfterClass
	public static void stopStubServer() {
		if (stubServer != null) stubServer.stop(0);
	}

	@Before
	public void setup() {
		segmentForUser.clear();
	}

	@Test
	public void checkFlatXForOneSegment() throws Exception {
		// user 1 belongs to p1
		segmentForUser.put(1, "p1");
		List<String> segments = new ArrayList<>();
		segments.add("p1");
		OfferRequest offerRequest = new OfferRequest(1, "FLATX", 10, segments);
		boolean result = addOffer(offerRequest);
		Assert.assertTrue(result);

		// apply offer
		int applied = applyOffer(200, 1, 1);
		Assert.assertEquals(190, applied);
	}

	@Test
	public void checkPercentOffer() throws Exception {
		// user 2 belongs to p2
		segmentForUser.put(2, "p2");
		List<String> segments = new ArrayList<>();
		segments.add("p2");
		OfferRequest offerRequest = new OfferRequest(2, "PERCENTX", 10, segments);
		boolean result = addOffer(offerRequest);
		Assert.assertTrue(result);

		int applied = applyOffer(200, 2, 2);
		// 10% of 200 = 20 -> 180
		Assert.assertEquals(180, applied);
	}

	@Test
	public void checkNoOfferForSegment() throws Exception {
		// user 3 belongs to p3 but restaurant has offer only for p1
		segmentForUser.put(3, "p3");
		List<String> segments = new ArrayList<>();
		segments.add("p1");
		OfferRequest offerRequest = new OfferRequest(3, "FLATX", 50, segments);
		boolean result = addOffer(offerRequest);
		Assert.assertTrue(result);

		int applied = applyOffer(200, 3, 3);
		// no match -> 200
		Assert.assertEquals(200, applied);
	}

	@Test
	public void checkMultipleOffersPrecedence() throws Exception {
		// user 4 belongs to p1
		segmentForUser.put(4, "p1");
		// first offer: FLATX 30
		List<String> s1 = new ArrayList<>(); s1.add("p1");
		OfferRequest offer1 = new OfferRequest(4, "FLATX", 30, s1);
		Assert.assertTrue(addOffer(offer1));

		// second offer: FLATX 10 (also matches)
		List<String> s2 = new ArrayList<>(); s2.add("p1");
		OfferRequest offer2 = new OfferRequest(4, "FLATX", 10, s2);
		Assert.assertTrue(addOffer(offer2));

		// Expect first-match semantics -> first added (30) applies -> 200-30 = 170
		int applied = applyOffer(200, 4, 4);
		Assert.assertEquals(170, applied);
	}

	@Test
	public void checkOfferForMultipleSegments() throws Exception {
		// user 5 belongs to p2
		segmentForUser.put(5, "p2");
		List<String> segs = new ArrayList<>(); segs.add("p1"); segs.add("p2");
		OfferRequest offer = new OfferRequest(5, "FLATX", 25, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(300, 5, 5);
		Assert.assertEquals(275, applied);
	}

	@Test
	public void checkOfferValueGreaterThanCart() throws Exception {
		// user 6 belongs to p1
		segmentForUser.put(6, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(6, "FLATX", 250, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 6, 6);
		// current implementation subtracts blindly -> negative value expected
		Assert.assertEquals(-50, applied);
	}

	@Test
	public void checkInvalidOfferTypeTreatedAsPercent() throws Exception {
		// user 7 belongs to p1
		segmentForUser.put(7, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(7, "UNKNOWN", 10, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 7, 7);
		// treated as percent -> 10% -> 180
		Assert.assertEquals(180, applied);
	}

	@Test
	public void checkZeroFlatOfferValue() throws Exception {
		// user 8 belongs to p1, offer with 0 discount
		segmentForUser.put(8, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(18, "FLATX", 0, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 8, 18);
		// 0 discount -> 200 - 0 = 200
		Assert.assertEquals(200, applied);
	}

	@Test
	public void checkZeroPercentOffer() throws Exception {
		// user 9 belongs to p2, offer with 0% discount
		segmentForUser.put(9, "p2");
		List<String> segs = new ArrayList<>(); segs.add("p2");
		OfferRequest offer = new OfferRequest(19, "PERCENTX", 0, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(300, 9, 19);
		// 0% discount -> 300 - 0 = 300
		Assert.assertEquals(300, applied);
	}

	@Test
	public void checkFullPercentDiscount() throws Exception {
		// user 10 belongs to p1, offer with 100% discount
		segmentForUser.put(10, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(20, "PERCENTX", 100, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(500, 10, 20);
		// 100% discount -> 500 - 500 = 0
		Assert.assertEquals(0, applied);
	}

	@Test
	public void checkZeroCartValue() throws Exception {
		// user 11 belongs to p1, but cart is 0
		segmentForUser.put(11, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(21, "FLATX", 10, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(0, 11, 21);
		// 0 - 10 = -10
		Assert.assertEquals(-10, applied);
	}

	@Test
	public void checkMultipleRestaurentsSameUser() throws Exception {
		// user 12 belongs to p1 and places orders with 2 different restaurants
		segmentForUser.put(12, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		
		// restaurant 22 with 15% discount
		OfferRequest offer1 = new OfferRequest(22, "PERCENTX", 15, segs);
		Assert.assertTrue(addOffer(offer1));
		
		// restaurant 23 with 25 flat discount
		OfferRequest offer2 = new OfferRequest(23, "FLATX", 25, segs);
		Assert.assertTrue(addOffer(offer2));

		int applied1 = applyOffer(200, 12, 22);
		// 15% of 200 = 30 discount -> 170
		Assert.assertEquals(170, applied1);
		
		int applied2 = applyOffer(200, 12, 23);
		// 25 discount -> 175
		Assert.assertEquals(175, applied2);
	}

	@Test
	public void checkLargeCartWithPercentDiscount() throws Exception {
		// user 13 belongs to p2, large cart value
		segmentForUser.put(13, "p2");
		List<String> segs = new ArrayList<>(); segs.add("p2");
		OfferRequest offer = new OfferRequest(24, "PERCENTX", 20, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(5000, 13, 24);
		// 20% of 5000 = 1000 discount -> 4000
		Assert.assertEquals(4000, applied);
	}

	@Test
	public void checkOfferForMultipleSegmentsP2AndP3() throws Exception {
		// user 14 belongs to p3, offer valid for p2 and p3
		segmentForUser.put(14, "p3");
		List<String> segs = new ArrayList<>(); segs.add("p2"); segs.add("p3");
		OfferRequest offer = new OfferRequest(25, "FLATX", 50, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(400, 14, 25);
		// p3 is in segment list -> 400 - 50 = 350
		Assert.assertEquals(350, applied);
	}

	@Test
	public void checkDiscountExactlyEqualsCart() throws Exception {
		// user 15 belongs to p1, discount equals exact cart value
		segmentForUser.put(15, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(26, "FLATX", 250, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(250, 15, 26);
		// 250 - 250 = 0
		Assert.assertEquals(0, applied);
	}

	@Test
	public void checkSmallPercentageDiscount() throws Exception {
		// user 16 belongs to p2, small percentage discount
		segmentForUser.put(16, "p2");
		List<String> segs = new ArrayList<>(); segs.add("p2");
		OfferRequest offer = new OfferRequest(27, "PERCENTX", 5, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(1000, 16, 27);
		// 5% of 1000 = 50 discount -> 950
		Assert.assertEquals(950, applied);
	}

	@Test
	public void checkLargeFlatDiscount() throws Exception {
		// user 17 belongs to p1, large flat discount
		segmentForUser.put(17, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(28, "FLATX", 500, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(1000, 17, 28);
		// 1000 - 500 = 500
		Assert.assertEquals(500, applied);
	}

	@Test
	public void checkUserInP3SegmentOnly() throws Exception {
		// user 18 belongs to p3 segment only
		segmentForUser.put(18, "p3");
		List<String> segs = new ArrayList<>(); segs.add("p3");
		OfferRequest offer = new OfferRequest(29, "FLATX", 75, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(500, 18, 29);
		// 500 - 75 = 425
		Assert.assertEquals(425, applied);
	}

	@Test
	public void checkFiftyPercentDiscount() throws Exception {
		// user 19 belongs to p1, 50% discount
		segmentForUser.put(19, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(30, "PERCENTX", 50, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(400, 19, 30);
		// 50% of 400 = 200 discount -> 200
		Assert.assertEquals(200, applied);
	}

	@Test
	public void checkFlatVsPercentOfferConflict() throws Exception {
		// user 20 belongs to p1
		// Two conflicting offers: FLATX 50 vs PERCENTX 20%
		segmentForUser.put(20, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		
		// First offer: FLATX 50 (creates first)
		OfferRequest offer1 = new OfferRequest(31, "FLATX", 50, segs);
		Assert.assertTrue(addOffer(offer1));
		
		// Second offer: PERCENTX 20 (creates second)
		OfferRequest offer2 = new OfferRequest(31, "PERCENTX", 20, segs);
		Assert.assertTrue(addOffer(offer2));

		int applied = applyOffer(200, 20, 31);
		// First-match semantics: FLATX 50 applies first -> 200 - 50 = 150
		// (Not 20% which would be 160)
		Assert.assertEquals(150, applied);
	}

	@Test
	public void checkRoundingOnPercentDiscount() throws Exception {
		// user 21 belongs to p1, odd decimal calculation
		segmentForUser.put(21, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(32, "PERCENTX", 33, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(100, 21, 32);
		// 33% of 100 = 33.0 -> truncate to 33 (int casting)
		// 100 - 33 = 67
		Assert.assertEquals(67, applied);
	}

	@Test
	public void checkNegativeFlatOfferValue() throws Exception {
		// user 22 belongs to p1, offer with negative value
		segmentForUser.put(22, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(33, "FLATX", -10, segs);
		// Negative offer should still process (system doesn't validate)
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 22, 33);
		// 200 - (-10) = 210 (bonus instead of discount!)
		Assert.assertEquals(210, applied);
	}

	@Test
	public void checkNegativePercentOfferValue() throws Exception {
		// user 23 belongs to p1, negative percentage
		segmentForUser.put(23, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(34, "PERCENTX", -10, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 23, 34);
		// -10% -> 200 - (200 * -10 * 0.01) = 200 - (-20) = 220
		Assert.assertEquals(220, applied);
	}

	@Test
	public void checkOfferWithEmptySegmentList() throws Exception {
		// user 24 belongs to p1
		segmentForUser.put(24, "p1");
		List<String> emptySegs = new ArrayList<>();
		// No segments in offer
		OfferRequest offer = new OfferRequest(35, "FLATX", 30, emptySegs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 24, 35);
		// Empty segment list -> no match -> 200
		Assert.assertEquals(200, applied);
	}

	@Test
	public void checkDuplicateOfferForSameRestaurant() throws Exception {
		// user 25 belongs to p1
		segmentForUser.put(25, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		
		// Create same offer twice for same restaurant
		OfferRequest offer = new OfferRequest(36, "FLATX", 30, segs);
		Assert.assertTrue(addOffer(offer));
		Assert.assertTrue(addOffer(offer)); // Add duplicate

		int applied = applyOffer(200, 25, 36);
		// Both stored in system -> first match applies (30)
		// Result: 200 - 30 = 170
		Assert.assertEquals(170, applied);
	}

	@Test
	public void checkRestaurantWithoutAnyOffers() throws Exception {
		// user 26 belongs to p1
		segmentForUser.put(26, "p1");
		// NO OFFERS CREATED for restaurant 37

		int applied = applyOffer(200, 26, 37);
		// No offer exists -> cart unchanged -> 200
		Assert.assertEquals(200, applied);
	}

	@Test
	public void checkVeryLargeOfferValue() throws Exception {
		// user 27 belongs to p1
		segmentForUser.put(27, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(38, "FLATX", 1000000, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(200, 27, 38);
		// Massive discount > cart -> 200 - 1000000 = -999800
		Assert.assertEquals(-999800, applied);
	}

	@Test
	public void checkVeryHighPercentageValue() throws Exception {
		// user 28 belongs to p1
		segmentForUser.put(28, "p1");
		List<String> segs = new ArrayList<>(); segs.add("p1");
		OfferRequest offer = new OfferRequest(39, "PERCENTX", 999, segs);
		Assert.assertTrue(addOffer(offer));

		int applied = applyOffer(100, 28, 39);
		// 999% of 100 = 999 (not capped at 100%)
		// 100 - 999 = -899
		Assert.assertEquals(-899, applied);
	}

	public boolean addOffer(OfferRequest offerRequest) throws Exception {
		String urlString = "http://localhost:9001/api/v1/offer";
		URL url = new URL(urlString);
		HttpURLConnection con = (HttpURLConnection) url.openConnection();
		con.setDoOutput(true);
		con.setRequestProperty("Content-Type", "application/json");

		ObjectMapper mapper = new ObjectMapper();

		String POST_PARAMS = mapper.writeValueAsString(offerRequest);
		OutputStream os = con.getOutputStream();
		os.write(POST_PARAMS.getBytes());
		os.flush();
		os.close();
		int responseCode = con.getResponseCode();
		System.out.println("POST Response Code :: " + responseCode);

		return responseCode == HttpURLConnection.HTTP_OK || responseCode == HttpURLConnection.HTTP_CREATED || responseCode==0;
	}

	public int applyOffer(int cartValue, int userId, int restaurantId) throws Exception {
		String urlString = "http://localhost:9001/api/v1/cart/apply_offer";
		URL url = new URL(urlString);
		HttpURLConnection con = (HttpURLConnection) url.openConnection();
		con.setDoOutput(true);
		con.setRequestProperty("Content-Type", "application/json");

		ObjectMapper mapper = new ObjectMapper();
		String body = String.format("{\"cart_value\":%d,\"user_id\":%d,\"restaurant_id\":%d}", cartValue, userId, restaurantId);
		OutputStream os = con.getOutputStream();
		os.write(body.getBytes());
		os.flush();
		os.close();

		int responseCode = con.getResponseCode();
		System.out.println("Apply POST Response Code :: " + responseCode);
		if (responseCode == HttpURLConnection.HTTP_OK) {
			BufferedReader in = new BufferedReader(new InputStreamReader(con.getInputStream()));
			String inputLine;
			StringBuilder response = new StringBuilder();
			while ((inputLine = in.readLine()) != null) {
				response.append(inputLine);
			}
			in.close();
			ApplyResult r = mapper.readValue(response.toString(), ApplyResult.class);
			return r.getCart_value();
		}
		return cartValue;
	}

	// helper classes for parsing
	static class ApplyResult {
		private int cart_value;
		public ApplyResult() {}
		public int getCart_value() { return cart_value; }
		public void setCart_value(int v) { this.cart_value = v; }
	}

}
