package ru.practicum.moviehub.http;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Year;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static ru.practicum.moviehub.http.MoviesHandler.DELETE;
import static ru.practicum.moviehub.http.MoviesHandler.GET;
import static ru.practicum.moviehub.http.MoviesHandler.MOVIES_PATH;
import static ru.practicum.moviehub.http.MoviesHandler.POST;

class MoviesApiTest {
    private static final String JSON = "application/json; charset=UTF-8";
    private final Gson gson = new Gson();
    private final HttpClient client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(2))
            .build();
    private MoviesServer server;

    @BeforeEach
    void startServer() {
        server = new MoviesServer(new MoviesStore(), 0);
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void getMovies_whenEmpty_returnsEmptyArray() throws Exception {
        assertEquals(List.of(), getMovies(MOVIES_PATH));
    }

    @Test
    void getMovies_returnsSavedMovies() throws Exception {
        Movie first = addMovie("Матрица", 1999);
        Movie second = addMovie("Интерстеллар", 2014);

        List<Movie> movies = getMovies(MOVIES_PATH);
        assertEquals(2, movies.size());
        assertTrue(movies.contains(first));
        assertTrue(movies.contains(second));
        assertNotEquals(first.id(), second.id());
    }

    @Test
    void postMovie_returnsCreatedMovieWithId() throws Exception {
        Movie movie = addMovie("Начало", 2010);
        assertEquals("Начало", movie.title());
        assertEquals(2010, movie.year());
        assertTrue(movie.id() > 0);
    }

    @Test
    void postMovie_rejectsEmptyTitle() throws Exception {
        for (String title : new String[]{"", "   "}) {
            assertValidationError(post(movieJson(title, 2010), JSON));
        }
    }

    @Test
    void postMovie_rejectsTitleLongerThan100Characters() throws Exception {
        assertValidationError(post(movieJson("а".repeat(101), 2010), JSON));
    }

    @Test
    void postMovie_rejectsYearOutsideRange() throws Exception {
        assertValidationError(post(movieJson("Начало", 1887), JSON));
        assertValidationError(post(movieJson("Начало", Year.now().getValue() + 2), JSON));
    }

    @Test
    void postMovie_acceptsBoundaryValues() throws Exception {
        assertEquals(1888, addMovie("а".repeat(100), 1888).year());
        int maxYear = Year.now().getValue() + 1;
        assertEquals(maxYear, addMovie("Премьера", maxYear).year());
    }

    @Test
    void postMovie_rejectsWrongOrMissingContentType() throws Exception {
        String body = movieJson("Начало", 2010);
        assertError(415, post(body, "text/plain"));
        assertError(415, post(body, "application/jsonp"));
        assertError(415, post(body, null));
    }

    @Test
    void postMovie_rejectsMalformedJson() throws Exception {
        assertError(400, post("{", JSON));
        assertError(400, post("{title:'Начало',year:2010}", JSON));
        assertError(400, post("", JSON));
    }

    @Test
    void postMovie_reportsInvalidFieldsTogether() throws Exception {
        HttpResponse<String> response = post("{\"title\":42,\"year\":\"2010\"}", JSON);
        assertValidationError(response);
        assertEquals(2, bodyObject(response).getAsJsonArray("details").size());
        assertValidationError(post("{}", JSON));
        assertValidationError(post("{\"title\":\"Начало\",\"year\":2010.5}", JSON));
        assertEquals(List.of(), getMovies(MOVIES_PATH));
    }

    @Test
    void getMovie_returnsMovieById() throws Exception {
        Movie movie = addMovie("Начало", 2010);
        HttpResponse<String> response = send(GET, MOVIES_PATH + "/" + movie.id());
        assertResponse(200, response);
        assertEquals(movie, gson.fromJson(response.body(), Movie.class));
    }

    @Test
    void getMovie_returns404ForUnknownId() throws Exception {
        assertError(404, send(GET, MOVIES_PATH + "/42"));
    }

    @Test
    void getMovie_returns400ForInvalidId() throws Exception {
        assertError(400, send(GET, MOVIES_PATH + "/abc"));
    }

    @Test
    void deleteMovie_removesMovieAndReturnsNoBody() throws Exception {
        Movie movie = addMovie("Начало", 2010);
        String path = MOVIES_PATH + "/" + movie.id();

        HttpResponse<String> response = send(DELETE, path);
        assertResponse(204, response);
        assertEquals("", response.body());
        assertError(404, send(GET, path));
        assertError(404, send(DELETE, path));
        assertEquals(List.of(), getMovies(MOVIES_PATH));
    }

    @Test
    void deleteMovie_returns404ForUnknownId() throws Exception {
        assertError(404, send(DELETE, MOVIES_PATH + "/42"));
    }

    @Test
    void deleteMovie_returns400ForInvalidId() throws Exception {
        assertError(400, send(DELETE, MOVIES_PATH + "/abc"));
    }

    @Test
    void filterMovies_returnsOnlyMoviesFromRequestedYear() throws Exception {
        Movie first = addMovie("Начало", 2010);
        Movie second = addMovie("Остров проклятых", 2010);
        addMovie("Матрица", 1999);

        List<Movie> movies = getMovies(MOVIES_PATH + "?year=2010");
        assertEquals(2, movies.size());
        assertTrue(movies.contains(first));
        assertTrue(movies.contains(second));
    }

    @Test
    void filterMovies_withoutMatches_returnsEmptyArray() throws Exception {
        addMovie("Матрица", 1999);
        assertEquals(List.of(), getMovies(MOVIES_PATH + "?year=2010"));
    }

    @Test
    void filterMovies_returns400ForInvalidYear() throws Exception {
        for (String query : new String[]{"year=abc", "year=", "sort=title", "year=1887",
                "year=2010&year=2014", "year=" + (Year.now().getValue() + 2)}) {
            assertError(400, send(GET, MOVIES_PATH + "?" + query));
        }
    }

    @Test
    void unsupportedMethods_return405WithAllowHeader() throws Exception {
        HttpResponse<String> collection = send("PUT", MOVIES_PATH);
        assertError(405, collection);
        assertEquals(GET + ", " + POST, collection.headers().firstValue("Allow").orElse(""));

        HttpResponse<String> item = send("PATCH", MOVIES_PATH + "/1");
        assertError(405, item);
        assertEquals(GET + ", " + DELETE, item.headers().firstValue("Allow").orElse(""));
    }

    @Test
    void unknownPath_returnsJson404() throws Exception {
        assertError(404, send(GET, MOVIES_PATH + "-extra"));
        assertError(404, send(GET, MOVIES_PATH + "/1/extra"));
    }

    private Movie addMovie(String title, int year) throws Exception {
        HttpResponse<String> response = post(movieJson(title, year), JSON);
        assertResponse(201, response);
        return gson.fromJson(response.body(), Movie.class);
    }

    private List<Movie> getMovies(String path) throws Exception {
        HttpResponse<String> response = send(GET, path);
        assertResponse(200, response);
        return gson.fromJson(response.body(), new ListOfMoviesTypeToken());
    }

    private String movieJson(String title, int year) {
        JsonObject movie = new JsonObject();
        movie.addProperty("title", title);
        movie.addProperty("year", year);
        return movie.toString();
    }

    private HttpResponse<String> post(String body, String contentType) throws Exception {
        HttpRequest.Builder builder = request(MOVIES_PATH);
        if (contentType != null) {
            builder.header("Content-Type", contentType);
        }

        return client.send(builder.method(POST, HttpRequest.BodyPublishers.ofString(body)).build(),
                HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpResponse<String> send(String method, String path) throws Exception {
        HttpRequest request = request(path)
                .method(method, HttpRequest.BodyPublishers.noBody())
                .build();
        return client.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://localhost:" + server.getPort() + path))
                .timeout(Duration.ofSeconds(2));
    }

    private void assertResponse(int status, HttpResponse<String> response) {
        assertEquals(status, response.statusCode(), response.body());
        assertEquals(JSON, response.headers().firstValue("Content-Type").orElse(""));
    }

    private void assertError(int status, HttpResponse<String> response) {
        assertResponse(status, response);
        assertFalse(bodyObject(response).get("error").getAsString().isBlank());
    }

    private void assertValidationError(HttpResponse<String> response) {
        assertError(422, response);
        JsonArray details = bodyObject(response).getAsJsonArray("details");
        assertFalse(details.isEmpty());
        details.forEach(detail -> assertTrue(detail.getAsJsonPrimitive().isString()));
    }

    private JsonObject bodyObject(HttpResponse<String> response) {
        return JsonParser.parseString(response.body()).getAsJsonObject();
    }
}