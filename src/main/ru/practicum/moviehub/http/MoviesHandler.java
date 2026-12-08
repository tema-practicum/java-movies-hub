package ru.practicum.moviehub.http;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.sun.net.httpserver.HttpExchange;
import ru.practicum.moviehub.model.Movie;
import ru.practicum.moviehub.store.MoviesStore;

import java.io.IOException;
import java.io.StringReader;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.time.Year;
import java.util.ArrayList;
import java.util.List;

public class MoviesHandler extends BaseHttpHandler {
    public static final String MOVIES_PATH = "/movies";
    public static final String GET = "GET";
    public static final String POST = "POST";
    public static final String DELETE = "DELETE";

    private static final String MOVIE_PREFIX = MOVIES_PATH + "/";
    private static final int MIN_YEAR = 1888;
    private static final int MAX_TITLE_LENGTH = 100;

    private final MoviesStore storage;

    public MoviesHandler(MoviesStore storage) {
        this.storage = storage;
    }

    @Override
    public void handle(HttpExchange exchange) throws IOException {
        try (exchange) {
            String path = exchange.getRequestURI().getPath();

            if (path.equals(MOVIES_PATH)) {
                handleCollection(exchange);
            } else if (path.startsWith(MOVIE_PREFIX) && path.indexOf('/', MOVIE_PREFIX.length()) == -1) {
                handleMovie(exchange, path.substring(MOVIE_PREFIX.length()));
            } else {
                sendError(exchange, 404, "Маршрут не найден");
            }
        }
    }

    private void handleCollection(HttpExchange exchange) throws IOException {
        switch (exchange.getRequestMethod()) {
            case GET -> getMovies(exchange);
            case POST -> addMovie(exchange);
            default -> methodNotAllowed(exchange, GET + ", " + POST);
        }
    }

    private void handleMovie(HttpExchange exchange, String idText) throws IOException {
        String method = exchange.getRequestMethod();
        if (!method.equals(GET) && !method.equals(DELETE)) {
            methodNotAllowed(exchange, GET + ", " + DELETE);
            return;
        }

        int id;
        try {
            id = Integer.parseInt(idText);
        } catch (NumberFormatException e) {
            sendError(exchange, 400, "Некорректный ID");
            return;
        }

        if (method.equals(DELETE)) {
            if (storage.delete(id)) {
                sendNoContent(exchange);
            } else {
                sendError(exchange, 404, "Фильм не найден");
            }
            return;
        }

        Movie movie = storage.find(id);
        if (movie == null) {
            sendError(exchange, 404, "Фильм не найден");
        } else {
            sendJson(exchange, 200, movie);
        }
    }

    private void getMovies(HttpExchange exchange) throws IOException {
        String query = exchange.getRequestURI().getRawQuery();
        if (query == null) {
            sendJson(exchange, 200, storage.findAll());
            return;
        }

        if (query.startsWith("year=")) {
            String value = URLDecoder.decode(query.substring("year=".length()), StandardCharsets.UTF_8);
            if (value.matches("[0-9]{4}")) {
                int year = Integer.parseInt(value);
                if (year >= MIN_YEAR && year <= maxYear()) {
                    sendJson(exchange, 200, storage.findByYear(year));
                    return;
                }
            }
        }

        sendError(exchange, 400, "Некорректный параметр запроса — 'year'");
    }

    private void addMovie(HttpExchange exchange) throws IOException {
        String contentType = exchange.getRequestHeaders().getFirst("Content-Type");
        if (contentType == null
                || !contentType.split(";", 2)[0].trim().equalsIgnoreCase("application/json")) {
            sendError(exchange, 415, "Ожидается Content-Type application/json");
            return;
        }

        String body = new String(exchange.getRequestBody().readAllBytes(), StandardCharsets.UTF_8);
        JsonElement data;
        try (JsonReader reader = new JsonReader(new StringReader(body))) {
            data = gson.getAdapter(JsonElement.class).read(reader);
            if (reader.peek() != JsonToken.END_DOCUMENT) {
                sendError(exchange, 400, "Некорректный JSON");
                return;
            }
        } catch (IOException | JsonParseException e) {
            sendError(exchange, 400, "Некорректный JSON");
            return;
        }

        if (!data.isJsonObject()) {
            sendValidationError(exchange, List.of("тело запроса должно быть JSON-объектом"));
            return;
        }

        JsonObject movie = data.getAsJsonObject();
        List<String> details = new ArrayList<>();
        String title = readTitle(movie.get("title"), details);
        int year = readYear(movie.get("year"), details);

        if (details.isEmpty()) {
            sendJson(exchange, 201, storage.add(title, year));
        } else {
            sendValidationError(exchange, details);
        }
    }

    private String readTitle(JsonElement value, List<String> details) {
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            details.add("название должно быть строкой");
            return "";
        }

        String title = value.getAsString();
        if (title.isBlank()) {
            details.add("название не должно быть пустым");
        } else if (title.codePointCount(0, title.length()) > MAX_TITLE_LENGTH) {
            details.add("название должно содержать не более " + MAX_TITLE_LENGTH + " символов");
        }
        return title;
    }

    private int readYear(JsonElement value, List<String> details) {
        int upperYear = maxYear();
        if (value != null && value.isJsonPrimitive() && value.getAsJsonPrimitive().isNumber()) {
            try {
                int year = value.getAsBigDecimal().intValueExact();
                if (year >= MIN_YEAR && year <= upperYear) {
                    return year;
                }
            } catch (ArithmeticException | NumberFormatException e) {
                details.add("год должен быть целым числом");
                return 0;
            }
        }

        details.add("год должен быть целым числом между " + MIN_YEAR + " и " + upperYear);
        return 0;
    }

    private int maxYear() {
        return Year.now().getValue() + 1;
    }
}