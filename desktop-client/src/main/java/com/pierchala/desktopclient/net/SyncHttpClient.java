package com.pierchala.desktopclient.net;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.datatype.jsr310.JavaTimeModule;
import com.pierchala.synccore.model.*;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

public class SyncHttpClient {

    private static final String SERVER_PUSH_URL = "http://localhost:8080/api/sync/push";
    private static final String SERVER_PULL_URL = "http://localhost:8080/api/sync/pull";

    private final HttpClient httpClient;
    private final ObjectMapper objectMapper;

    public SyncHttpClient() {
        this.httpClient = HttpClient.newBuilder()
                .connectTimeout(Duration.ofSeconds(5))
                .build();
        this.objectMapper = new ObjectMapper();
        this.objectMapper.registerModule(new JavaTimeModule());
    }

    public SyncBatchResponse pushSync(SyncBatchRequest batchRequest) throws IOException, InterruptedException {
        String jsonPayload = objectMapper.writeValueAsString(batchRequest);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(SERVER_PUSH_URL))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), SyncBatchResponse.class);
        } else {
            throw new IOException("Server responded with HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    public SyncPullResponse pullSync(Instant since) throws IOException, InterruptedException {
        String url = SERVER_PULL_URL;
        if (since != null) {
            url += "?since=" + since.toString();
        }

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create(url))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), SyncPullResponse.class);
        } else {
            throw new IOException("Server responded with HTTP " + response.statusCode() + ": " + response.body());
        }
    }

    public Optional<OrderDto> fetchServerOrderById(UUID orderId) throws IOException, InterruptedException {
        SyncPullResponse response = pullSync(null);
        return response.items().stream()
                .filter(item -> item.id().equals(orderId))
                .findFirst();
    }

    public List<ProductDto> pullProducts() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/inventory/products"))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), new TypeReference<List<ProductDto>>() {});
        } else {
            throw new IOException("Failed to pull products, HTTP " + response.statusCode());
        }
    }

    public List<CustomerDto> pullCustomers() throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/crm/customers"))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .GET()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), new TypeReference<List<CustomerDto>>() {});
        } else {
            throw new IOException("Failed to pull customers, HTTP " + response.statusCode());
        }
    }

    public CustomerDto pushCustomer(CustomerDto customer) throws IOException, InterruptedException {
        String jsonPayload = objectMapper.writeValueAsString(customer);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/crm/customers"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), CustomerDto.class);
        } else {
            throw new IOException("Failed to push customer, HTTP " + response.statusCode());
        }
    }

    public void deleteCustomer(UUID customerId) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/crm/customers/" + customerId))
                .timeout(Duration.ofSeconds(10))
                .DELETE()
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() != 200 && response.statusCode() != 204) {
            throw new IOException("Failed to delete customer: " + response.statusCode());
        }
    }

    public ProductDto pushProduct(ProductDto product) throws IOException, InterruptedException {
        String jsonPayload = objectMapper.writeValueAsString(product);

        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/inventory/products"))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(jsonPayload))
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), ProductDto.class);
        } else {
            throw new IOException("Failed to push product: " + response.statusCode());
        }
    }

    public ProductDto receiveStock(UUID productId, int quantity) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/inventory/products" + productId + "/receive-stock?quantity=" + quantity))
                .timeout(Duration.ofSeconds(10))
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), ProductDto.class);
        } else {
            throw new IOException("Failed to receive stock: " + response.statusCode());
        }
    }

    public ProductDto issueStock(UUID productId, int quantity) throws IOException, InterruptedException {
        HttpRequest request = HttpRequest.newBuilder()
                .uri(URI.create("http://localhost:8080/api/inventory/products/" + productId + "/issue-stock?quantity=" + quantity))
                .timeout(Duration.ofSeconds(10))
                .header("Accept", "application/json")
                .POST(HttpRequest.BodyPublishers.noBody())
                .build();

        HttpResponse<String> response = httpClient.send(request, HttpResponse.BodyHandlers.ofString());

        if (response.statusCode() == 200) {
            return objectMapper.readValue(response.body(), ProductDto.class);
        } else {
            throw new IOException("Failed to issue stock, HTTP " + response.statusCode());
        }
    }
}