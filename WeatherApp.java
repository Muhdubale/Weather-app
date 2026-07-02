import javafx.application.Application;
import javafx.application.Platform;
import javafx.concurrent.Task;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.control.*;
import javafx.scene.image.Image;
import javafx.scene.image.ImageView;
import javafx.scene.layout.*;
import javafx.stage.Stage;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.LinkedHashSet;

public class WeatherApp extends Application {

    // TODO: put your real key here, or better: read it from an environment
    // variable (System.getenv("OWM_API_KEY")) so it's not hard-coded in source.
    private static final String API_KEY = System.getenv().getOrDefault("OWM_API_KEY", "YOUR_API_KEY");
    private static final String CURRENT_URL = "https://api.openweathermap.org/data/2.5/weather";
    private static final String FORECAST_URL = "https://api.openweathermap.org/data/2.5/forecast";
    private static final String ICON_URL = "https://openweathermap.org/img/wn/";
    private static final DateTimeFormatter TIME_FORMATTER = DateTimeFormatter.ofPattern("HH:mm:ss");

    // Keep the last raw (metric) reading so switching units doesn't need a new API call
    private JSONObject lastWeatherData;
    private final LinkedHashSet<String> searchHistory = new LinkedHashSet<>();

    public static void main(String[] args) {
        launch(args);
    }

    @Override
    public void start(Stage primaryStage) {
        primaryStage.setTitle("Weather Information App");

        TextField locationInput = new TextField();
        locationInput.setPromptText("Enter city, e.g. London or London,GB");
        Button searchButton = new Button("Search");
        ProgressIndicator spinner = new ProgressIndicator();
        spinner.setVisible(false);
        spinner.setMaxSize(20, 20);

        Label temperatureLabel = new Label();
        Label humidityLabel = new Label();
        Label windLabel = new Label();
        Label conditionsLabel = new Label();
        ImageView iconView = new ImageView();
        iconView.setFitWidth(60);
        iconView.setFitHeight(60);

        ComboBox<String> unitComboBox = new ComboBox<>();
        unitComboBox.getItems().addAll("Celsius", "Fahrenheit");
        unitComboBox.setValue("Celsius");

        TextArea forecastArea = new TextArea();
        forecastArea.setEditable(false);
        forecastArea.setPrefRowCount(6);

        ListView<String> historyList = new ListView<>();

        Label statusLabel = new Label();
        statusLabel.setStyle("-fx-text-fill: #b00020;");

        Runnable doSearch = () -> {
            String location = locationInput.getText() == null ? "" : locationInput.getText().trim();
            if (location.isEmpty()) {
                statusLabel.setText("Please enter a location.");
                return;
            }

            statusLabel.setText("");
            searchButton.setDisable(true);
            spinner.setVisible(true);

            Task<JSONObject[]> fetchTask = new Task<>() {
                @Override
                protected JSONObject[] call() throws Exception {
                    JSONObject current = getWeatherData(CURRENT_URL, location);
                    JSONObject forecast = getWeatherData(FORECAST_URL, location);
                    return new JSONObject[]{current, forecast};
                }
            };

            fetchTask.setOnSucceeded(evt -> {
                JSONObject[] result = fetchTask.getValue();
                lastWeatherData = result[0];
                updateWeatherInfo(lastWeatherData, unitComboBox.getValue(),
                        temperatureLabel, humidityLabel, windLabel, conditionsLabel, iconView);
                updateForecast(result[1], unitComboBox.getValue(), forecastArea);
                updateHistory(location, historyList);
                searchButton.setDisable(false);
                spinner.setVisible(false);
            });

            fetchTask.setOnFailed(evt -> {
                Throwable ex = fetchTask.getException();
                String message = (ex != null && ex.getMessage() != null)
                        ? ex.getMessage()
                        : "Unknown error";
                statusLabel.setText("Couldn't fetch weather: " + message);
                searchButton.setDisable(false);
                spinner.setVisible(false);
            });

            new Thread(fetchTask, "weather-fetch").start();
        };

        searchButton.setOnAction(e -> doSearch.run());
        locationInput.setOnAction(e -> doSearch.run()); // Enter key triggers search too

        // Re-render (no new API call) when the unit is switched
        unitComboBox.setOnAction(e -> {
            if (lastWeatherData != null) {
                updateWeatherInfo(lastWeatherData, unitComboBox.getValue(),
                        temperatureLabel, humidityLabel, windLabel, conditionsLabel, iconView);
            }
        });

        historyList.setOnMouseClicked(e -> {
            String selected = historyList.getSelectionModel().getSelectedItem();
            if (selected != null) {
                // history rows look like "HH:mm:ss - City"
                String city = selected.substring(selected.indexOf('-') + 1).trim();
                locationInput.setText(city);
                doSearch.run();
            }
        });

        HBox searchRow = new HBox(8, locationInput, searchButton, spinner);
        searchRow.setAlignment(Pos.CENTER_LEFT);

        VBox layout = new VBox(10);
        layout.setPadding(new Insets(10));
        layout.getChildren().addAll(
                searchRow,
                statusLabel,
                temperatureLabel, humidityLabel, windLabel, conditionsLabel, iconView,
                new HBox(8, new Label("Unit:"), unitComboBox),
                new Label("5-Day Forecast:"),
                forecastArea,
                new Label("Search History:"),
                historyList
        );

        Scene scene = new Scene(layout, 420, 680);
        primaryStage.setScene(scene);
        primaryStage.show();
    }

    /** Fetches weather JSON from either the "current" or "forecast" endpoint. */
    private JSONObject getWeatherData(String baseUrl, String location) throws Exception {
        String encodedLocation = URLEncoder.encode(location, StandardCharsets.UTF_8);
        String urlString = baseUrl + "?q=" + encodedLocation + "&appid=" + API_KEY + "&units=metric";
        URL url = new URL(urlString);
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        connection.setRequestMethod("GET");
        connection.setConnectTimeout(8000);
        connection.setReadTimeout(8000);

        int status = connection.getResponseCode();
        StringBuilder response = new StringBuilder();
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(
                status >= 200 && status < 300 ? connection.getInputStream() : connection.getErrorStream(),
                StandardCharsets.UTF_8))) {
            String line;
            while ((line = reader.readLine()) != null) {
                response.append(line);
            }
        } finally {
            connection.disconnect();
        }

        JSONObject json = new JSONObject(response.toString());
        if (status < 200 || status >= 300) {
            String message = json.optString("message", "HTTP " + status);
            throw new RuntimeException(message);
        }
        return json;
    }

    private double convertTemp(double celsius, String unit) {
        return "Fahrenheit".equals(unit) ? celsius * 9.0 / 5.0 + 32 : celsius;
    }

    private String tempUnitSymbol(String unit) {
        return "Fahrenheit".equals(unit) ? "°F" : "°C";
    }

    private void updateWeatherInfo(JSONObject weatherData, String unit, Label temperatureLabel,
                                    Label humidityLabel, Label windLabel, Label conditionsLabel, ImageView iconView) {
        JSONObject main = weatherData.getJSONObject("main");
        double tempC = main.getDouble("temp");
        temperatureLabel.setText(String.format("Temperature: %.1f %s", convertTemp(tempC, unit), tempUnitSymbol(unit)));
        humidityLabel.setText("Humidity: " + main.getInt("humidity") + "%");
        windLabel.setText("Wind Speed: " + weatherData.getJSONObject("wind").getDouble("speed") + " m/s");

        JSONObject weather = weatherData.getJSONArray("weather").getJSONObject(0);
        conditionsLabel.setText("Conditions: " + weather.getString("description"));

        String iconCode = weather.getString("icon");
        iconView.setImage(new Image(ICON_URL + iconCode + "@2x.png", true)); // background-load
    }

    /** Builds a simple daily summary from the 3-hour-step /forecast response. */
    private void updateForecast(JSONObject forecastData, String unit, TextArea forecastArea) {
        StringBuilder sb = new StringBuilder();
        JSONArray list = forecastData.getJSONArray("list");
        String lastDate = "";
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.getJSONObject(i);
            String dt = entry.getString("dt_txt"); // "2024-01-01 12:00:00"
            String date = dt.substring(0, 10);
            String time = dt.substring(11, 16);

            // one line per day around midday for a compact 5-day outlook
            if (!date.equals(lastDate) && time.equals("12:00")) {
                double tempC = entry.getJSONObject("main").getDouble("temp");
                String desc = entry.getJSONArray("weather").getJSONObject(0).getString("description");
                sb.append(String.format("%s: %.1f%s, %s%n", date, convertTemp(tempC, unit), tempUnitSymbol(unit), desc));
                lastDate = date;
            }
        }
        if (sb.length() == 0) {
            sb.append("Forecast data unavailable.");
        }
        forecastArea.setText(sb.toString());
    }

    private void updateHistory(String location, ListView<String> historyList) {
        // avoid piling up duplicate city entries
        historyList.getItems().removeIf(item -> item.substring(item.indexOf('-') + 1).trim().equalsIgnoreCase(location));
        String timestamp = LocalDateTime.now().format(TIME_FORMATTER);
        historyList.getItems().add(0, timestamp + " - " + location);
    }
}
