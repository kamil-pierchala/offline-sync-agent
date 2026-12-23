package com.pierchala.desktopclient;

import com.pierchala.desktopclient.db.*;
import com.pierchala.desktopclient.model.LocalOrder;
import com.pierchala.desktopclient.model.SyncLogEntry;
import com.pierchala.desktopclient.net.SyncHttpClient;
import com.pierchala.desktopclient.sync.SyncCoordinator;
import com.pierchala.synccore.model.OrderDto;
import com.pierchala.synccore.model.OrderItemDto;
import com.pierchala.synccore.model.ProductDto;
import com.pierchala.synccore.model.SyncStatus;
import com.pierchala.synccore.model.CustomerDto;
import com.pierchala.desktopclient.report.InvoicePdfGenerator;
import javafx.application.Application;
import javafx.application.Platform;
import javafx.beans.property.SimpleObjectProperty;
import javafx.beans.property.SimpleStringProperty;
import javafx.collections.FXCollections;
import javafx.collections.ObservableList;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.Scene;
import javafx.scene.chart.*;
import javafx.scene.control.*;
import javafx.scene.input.KeyCode;
import javafx.scene.layout.*;
import javafx.scene.paint.Color;
import javafx.scene.shape.Circle;
import javafx.stage.Stage;
import javafx.collections.transformation.FilteredList;
import javafx.collections.transformation.SortedList;
import javafx.stage.FileChooser;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;

import java.math.BigDecimal;
import java.time.Instant;
import java.time.LocalTime;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

public class ClientApp extends Application {

    private final CustomerDao customerDao = new CustomerDao();
    private final OrderDao orderDao = new OrderDao();
    private final SyncLogDao syncLogDao = new SyncLogDao();
    private final ProductDao productDao = new ProductDao();
    private final SyncCoordinator syncCoordinator = new SyncCoordinator(orderDao, new SyncHttpClient());
    private final ObservableList<CustomerDto> customerList = FXCollections.observableArrayList();
    private final ObservableList<LocalOrder> orderList = FXCollections.observableArrayList();
    private final ObservableList<ProductDto> productList = FXCollections.observableArrayList();
    private final ObservableList<OrderItemDto> selectedOrderItemsList = FXCollections.observableArrayList();
    private TableView<LocalOrder> tableView;
    private Scene mainScene;
    private TableView<OrderItemDto> itemsTableView;
    private Runnable dashboardRefresher = () -> {};

    // Background auto-sync scheduler and concurrency control
    private final ScheduledExecutorService autoSyncScheduler = Executors.newSingleThreadScheduledExecutor();
    private final AtomicBoolean isSyncing = new AtomicBoolean(false);

    // Status bar controls
    private final Circle connectionDot = new Circle(5, Color.web("#9ca3af"));
    private final Label connectionStatusLabel = new Label("Connecting...");
    private final Label syncActivityLabel = new Label("Ready");

    @Override
    public void init() {
        // SQLite's initialization before loading UI
        DatabaseManager.initializeDatabase();
    }

    @Override
    public void start(Stage stage) {
        stage.setTitle("Offline-First Sync Agent - Desktop Client");

        // Data input form
        TextField orderNumberField = new TextField();
        orderNumberField.setPromptText("Order Number (e.g., ORD-001)");
        orderNumberField.setPrefWidth(220);

        ComboBox<CustomerDto> customerComboBox = new ComboBox<>(customerList);
        customerComboBox.setPromptText("Select customer");
        customerComboBox.setPrefWidth(220);
        customerComboBox.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(CustomerDto item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : item.companyName());
            }
        });

        TextField amountField = new TextField();
        amountField.setPromptText("Total Amount (e.g., 1500.00)");
        amountField.setPrefWidth(190);

        Button addButton = new Button("Add Order (Offline / Local DB)");
        addButton.setStyle("-fx-background-color: #2563eb; -fx-text-fill: white; -fx-font-weight: bold;");

        Button syncButton = new Button("Sync Now");
        syncButton.setStyle("-fx-background-color: #16a34a; -fx-text-fill: white; -fx-font-weight: bold;");

        HBox.setHgrow(orderNumberField, Priority.ALWAYS);
        HBox.setHgrow(customerComboBox, Priority.ALWAYS);
        HBox.setHgrow(amountField, Priority.ALWAYS);

        HBox formBox = new HBox(10, orderNumberField, customerComboBox, amountField, addButton, syncButton);
        formBox.setPadding(new Insets(10));
        formBox.setAlignment(Pos.CENTER_LEFT);

        // Search and filter bar
        TextField searchField = new TextField();
        searchField.setPromptText("Search by order number or customer...");
        searchField.setPrefWidth(280);

        ComboBox<String> syncFilterBox = new ComboBox<>();
        syncFilterBox.getItems().addAll("ALL", "SYNCED", "DIRTY_CREATED", "DIRTY_UPDATED", "CONFLICT");
        syncFilterBox.setValue("ALL");

        Button clearFilterButton = new Button("Clear filters");
        Button exportCsvButton = new Button("Export CSV");
        exportCsvButton.setStyle("-fx-background-color: #0f766e; -fx-text-fill: white; -fx-font-weight: bold;");

        Button generateInvoiceButton = new Button("Generate Invoice (PDF)");
        generateInvoiceButton.setStyle("-fx-background-color: #7c3aed; -fx-text-fill: white; -fx-font-weight: bold;");

        Button sellerSettingsButton = new Button("Seller Info");
        sellerSettingsButton.setStyle("-fx-background-color: #4b5563; -fx-text-fill: white; -fx-font-weight: bold;");

        java.util.prefs.Preferences uiPrefs = java.util.prefs.Preferences.userNodeForPackage(ClientApp.class);
        boolean[] isDarkMode = { uiPrefs.getBoolean("darkMode", false) };

        Button themeToggleButton = new Button(isDarkMode[0] ? "Light Mode" : "Dark Mode");
        themeToggleButton.setStyle("-fx-background-color: #374151; -fx-text-fill: white; -fx-font-weight: bold;");

        Button syncHistoryButton = new Button("Sync History");
        syncHistoryButton.setStyle("-fx-font-size: 11px; -fx-padding: 2 8 2 8;");
        syncHistoryButton.setOnAction(e -> showSyncHistoryDialog());

        Button backupDbButton = new Button("Backup DB");
        backupDbButton.setStyle("-fx-font-size: 11px; -fx-padding: 2 8 2 8;");

        Button restoreDbButton = new Button("Restore DB");
        restoreDbButton.setStyle("-fx-font-size: 11px; -fx-padding: 2 8 2 8;");

        backupDbButton.setOnAction(e -> {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Save Local SQLite Database Backup");
            fileChooser.setInitialFileName("client_storage_backup.db");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQLite Database (*.db)", "*.db"));

            File targetFile = fileChooser.showSaveDialog(stage);
            if (targetFile != null) {
                try {
                    DatabaseManager.flushCheckpoint();
                    Files.copy(DatabaseManager.getDatabaseFilePath(), targetFile.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                    syncActivityLabel.setText("Database backup saved: " + targetFile.getName());
                } catch (IOException ex) {
                    showAlert("Backup Error", "Failed to create database backup: " + ex.getMessage());
                }
            }
        });

        restoreDbButton.setOnAction(e -> {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Select SQLite Database Backup to Restore");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("SQLite Database (*.db)", "*.db"));

            File sourceFile = fileChooser.showOpenDialog(stage);
            if (sourceFile != null) {
                Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
                confirm.setTitle("Confirm Database Restore");
                confirm.setHeaderText("Overwrite current local database with backup?");
                confirm.setContentText("All unsynced local changes not present in '" + sourceFile.getName() + "' will be replaced.");
                applyCurrentTheme(confirm);

                confirm.showAndWait().ifPresent(response -> {
                    if (response == ButtonType.OK) {
                        try {
                            DatabaseManager.flushCheckpoint();
                            Files.copy(sourceFile.toPath(), DatabaseManager.getDatabaseFilePath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
                            DatabaseManager.initializeDatabase();
                            refreshTable();
                            syncActivityLabel.setText("Database restored from: " + sourceFile.getName());
                        } catch (IOException ex) {
                            showAlert("Restore Error", "Failed to restore database: " + ex.getMessage());
                        }
                    }
                });
            }
        });

        Label summaryLabel = new Label("Visible orders: 0 | Total: 0.00");
        summaryLabel.getStyleClass().add("summary-label");

        Region filterSpacer = new Region();
        HBox.setHgrow(filterSpacer, Priority.ALWAYS);

        for (Button btn : List.of(addButton, syncButton, clearFilterButton, exportCsvButton,
                generateInvoiceButton, sellerSettingsButton, themeToggleButton)) {
            btn.setMinWidth(Region.USE_PREF_SIZE);
        }

        HBox filterBox = new HBox(10,
                new Label("Filter:"), searchField, syncFilterBox, clearFilterButton, filterSpacer, summaryLabel);
        filterBox.setPadding(new Insets(4, 10, 4, 10));
        filterBox.setAlignment(Pos.CENTER_LEFT);
        filterBox.getStyleClass().add("filter-bar");

        HBox actionsBox = new HBox(10,
                exportCsvButton, generateInvoiceButton, sellerSettingsButton, themeToggleButton);
        actionsBox.setPadding(new Insets(0, 10, 4, 10));
        actionsBox.setAlignment(Pos.CENTER_LEFT);

        // Orders table view
        tableView = new TableView<>();
        tableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);

        TableColumn<LocalOrder, String> colNumber = new TableColumn<>("Order Number");
        colNumber.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().orderNumber()));

        TableColumn<LocalOrder, String> colCustomer = new TableColumn<>("Customer");
        colCustomer.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().customerName()));

        TableColumn<LocalOrder, BigDecimal> colAmount = new TableColumn<>("Total Amount");
        colAmount.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().totalAmount()));

        TableColumn<LocalOrder, Integer> colItemsCount = new TableColumn<>("Items");
        colItemsCount.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().items() != null ? cellData.getValue().items().size() : 0));

        TableColumn<LocalOrder, String> colStatus = new TableColumn<>("ERP Status");
        colStatus.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().status()));

        TableColumn<LocalOrder, SyncStatus> colSync = new TableColumn<>("Sync Status");
        colSync.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().syncStatus()));

        // Highlight sync status for better visibility
        colSync.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(SyncStatus item, boolean empty) {
                super.updateItem(item, empty);
                if (empty || item == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(item.name());
                    if (item == SyncStatus.DIRTY_CREATED) {
                        setStyle("-fx-text-fill: #ea580c; -fx-font-weight: bold;");
                    } else if (item == SyncStatus.DIRTY_UPDATED) {
                        setStyle("-fx-text-fill: #2563eb; -fx-font-weight: bold;");
                    } else if (item == SyncStatus.SYNCED) {
                        setStyle("-fx-text-fill: #16a34a; -fx-font-weight: bold;");
                    } else if (item == SyncStatus.CONFLICT) {
                        setStyle("-fx-text-fill: #9333ea; -fx-font-weight: bold;");
                    } else {
                        setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold;");
                    }
                }
            }
        });

        // Add columns exactly once
        tableView.getColumns().addAll(colNumber, colCustomer, colAmount, colItemsCount, colStatus, colSync);

        // Wrap orderList in FilteredList and SortedList for real-time search and sorting
        FilteredList<LocalOrder> filteredOrders = new FilteredList<>(orderList, p -> true);

        Runnable updateFilterAndSummary = () -> {
            String query = searchField.getText() == null ? "" : searchField.getText().trim().toLowerCase();
            String selectedSyncStatus = syncFilterBox.getValue();

            filteredOrders.setPredicate(order -> {
                boolean matchesStatus = "ALL".equals(selectedSyncStatus)
                        || order.syncStatus().name().equals(selectedSyncStatus);

                boolean matchesQuery = query.isEmpty()
                        || order.orderNumber().toLowerCase().contains(query)
                        || order.customerName().toLowerCase().contains(query);

                return matchesStatus && matchesQuery;
            });

            BigDecimal visibleTotal = filteredOrders.stream()
                    .map(LocalOrder::totalAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            summaryLabel.setText(String.format("Visible Orders: %d | Total: %s",
                    filteredOrders.size(), visibleTotal.toPlainString()));
        };

        searchField.textProperty().addListener((obs, oldVal, newVal) -> updateFilterAndSummary.run());
        syncFilterBox.valueProperty().addListener((obs, oldVal, newVal) -> updateFilterAndSummary.run());
        orderList.addListener((javafx.collections.ListChangeListener<LocalOrder>) c -> updateFilterAndSummary.run());

        clearFilterButton.setOnAction(e -> {
            searchField.clear();
            syncFilterBox.setValue("ALL");
        });

        SortedList<LocalOrder> sortedOrders = new SortedList<>(filteredOrders);
        sortedOrders.comparatorProperty().bind(tableView.comparatorProperty());
        tableView.setItems(sortedOrders);

        // Product catalog table view synced from central inventory
        TableView<ProductDto> productTableView = new TableView<>();
        productTableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);

        TableColumn<ProductDto, String> colProductCode = new TableColumn<>("Product Code");
        colProductCode.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().productCode()));

        TableColumn<ProductDto, String> colProductName = new TableColumn<>("Product Name");
        colProductName.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().name()));

        TableColumn<ProductDto, BigDecimal> colCatalogPrice = new TableColumn<>("Unit Price");
        colCatalogPrice.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().unitPrice()));

        TableColumn<ProductDto, Integer> colStockQty = new TableColumn<>("Stock Quantity");
        colStockQty.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().stockQuantity()));
        colStockQty.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(Integer stockQuantity, boolean empty) {
                super.updateItem(stockQuantity, empty);
                if (empty || stockQuantity == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(String.valueOf(stockQuantity));
                    if (stockQuantity == 0) {
                        setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold;");
                    } else if (stockQuantity < 5) {
                        setStyle("-fx-text-fill: #ea580c; -fx-font-weight: bold;");
                    } else {
                        setStyle("-fx-text-fill: #16a34a; -fx-font-weight: bold;");
                    }
                }
            }
        });

        productTableView.getColumns().addAll(colProductCode, colProductName, colCatalogPrice, colStockQty);

        // Search and stock filter bar for Inventory
        TextField productSearchField = new TextField();
        productSearchField.setPromptText("Search by product code or name...");
        productSearchField.setPrefWidth(280);

        ComboBox<String> stockFilterBox = new ComboBox<>();
        stockFilterBox.getItems().addAll("ALL", "LOW STOCK (< 5)", "OUT OF STOCK (0)");
        stockFilterBox.setValue("ALL");

        Button clearProductFilterBtn = new Button("Clear filters");

        Label productCountLabel = new Label("Visible products: 0");
        productCountLabel.getStyleClass().add("summary-label");

        Region productSpacer = new Region();
        HBox.setHgrow(productSpacer, Priority.ALWAYS);

        HBox productFilterBox = new HBox(10,
                new Label("Filter:"), productSearchField, stockFilterBox, clearProductFilterBtn, productSpacer, productCountLabel);
        productFilterBox.setPadding(new Insets(4, 10, 4, 10));
        productFilterBox.setAlignment(Pos.CENTER_LEFT);
        productFilterBox.getStyleClass().add("filter-bar");

        FilteredList<ProductDto> filteredProducts = new FilteredList<>(productList, p -> true);

        Runnable updateProductFilter = () -> {
            String query = productSearchField.getText() == null ? "" : productSearchField.getText().trim().toLowerCase();
            String stockMode = stockFilterBox.getValue();

            filteredProducts.setPredicate(product -> {
                boolean matchesQuery = query.isEmpty()
                        || product.productCode().toLowerCase().contains(query)
                        || product.name().toLowerCase().contains(query);

                boolean matchesStock = switch (stockMode) {
                    case "LOW STOCK (< 5)" -> product.stockQuantity() < 5;
                    case "OUT OF STOCK (0)" -> product.stockQuantity() == 0;
                    default -> true;
                };

                return matchesQuery && matchesStock;
            });

            productCountLabel.setText("Visible products: " + filteredProducts.size());
        };

        productSearchField.textProperty().addListener((obs, oldVal, newVal) -> updateProductFilter.run());
        stockFilterBox.valueProperty().addListener((obs, oldVal, newVal) -> updateProductFilter.run());
        productList.addListener((javafx.collections.ListChangeListener<ProductDto>) c -> updateProductFilter.run());

        clearProductFilterBtn.setOnAction(e -> {
            productSearchField.clear();
            stockFilterBox.setValue("ALL");
        });

        SortedList<ProductDto> sortedProducts = new SortedList<>(filteredProducts);
        sortedProducts.comparatorProperty().bind(productTableView.comparatorProperty());
        productTableView.setItems(sortedProducts);

        TextField newProductCodeField = new TextField();
        newProductCodeField.setPromptText("Product Code (e.g. MOU-LOGI-MX)");
        newProductCodeField.setPrefWidth(190);

        TextField newProductNameField = new TextField();
        newProductNameField.setPromptText("Product Name");

        TextField newProductPriceField = new TextField();
        newProductPriceField.setPromptText("Unit Price");
        newProductPriceField.setPrefWidth(110);

        TextField newProductStockField = new TextField();
        newProductStockField.setPromptText("Initial Stock");
        newProductStockField.setPrefWidth(100);

        Button addProductButton = new Button("Add Product");
        addProductButton.setStyle("-fx-background-color: #2563eb; -fx-text-fill: white; -fx-font-weight: bold;");

        HBox.setHgrow(newProductNameField, Priority.ALWAYS);
        HBox productFormBox = new HBox(10, newProductCodeField, newProductNameField, newProductPriceField, newProductStockField, addProductButton);
        productFormBox.setPadding(new Insets(10));
        productFormBox.setAlignment(Pos.CENTER_LEFT);

        addProductButton.setOnAction(e -> {
            String code = newProductCodeField.getText().trim();
            String name = newProductNameField.getText().trim();
            String priceString = newProductPriceField.getText().trim();
            String stockString = newProductStockField.getText().trim();

            if (code.isEmpty() || name.isEmpty() || priceString.isEmpty() || stockString.isEmpty()) {
                showAlert("Form Error", "All product fields are required.");
                return;
            }

            try {
                BigDecimal price = new BigDecimal(priceString);
                int stock = Integer.parseInt(stockString);
                if (price.compareTo(BigDecimal.ZERO) < 0 || stock < 0) {
                    showAlert("Validation Error", "Price and stock cannot be negative");
                    return;
                }

                ProductDto newProduct = new ProductDto(UUID.randomUUID(), code, name, price, stock, Instant.now());
                productDao.upsertAll(java.util.List.of(newProduct));
                refreshTable();

                newProductCodeField.clear();
                newProductNameField.clear();
                newProductPriceField.clear();
                newProductStockField.clear();
                syncActivityLabel.setText("Product added: " + code);

                CompletableFuture.runAsync(() -> {
                    try {
                        new SyncHttpClient().pushProduct(newProduct);
                    } catch (Exception ignored) {}
                });
            } catch (NumberFormatException ex) {
                showAlert("Validation Error", "Price must be a valid decimal and stock must be an integer.");
            }
        });

        newProductCodeField.setOnAction(e -> addProductButton.fire());
        newProductNameField.setOnAction(e -> addProductButton.fire());
        newProductPriceField.setOnAction(e -> addProductButton.fire());
        newProductStockField.setOnAction(e -> addProductButton.fire());

        // Context menu for editing products and receiving custom stock deliveries
        productTableView.setRowFactory(tableView -> {
            TableRow<ProductDto> row = new TableRow<>();
            ContextMenu inventoryMenu = new ContextMenu();

            MenuItem editProductItem = new MenuItem("Edit Product");
            MenuItem receiveCustomStock = new MenuItem("Receive Stock");
            receiveCustomStock.setStyle("-fx-text-fill: #16a34a; -fx-font-weight: bold;");

            MenuItem issueCustomStock = new MenuItem("Remove Stock");
            issueCustomStock.setStyle("-fx-text-fill: #ea580c; -fx-font-weight: bold;");

            editProductItem.setOnAction(event -> {
                ProductDto selected = row.getItem();
                if (selected != null) {
                    showEditProductDialog(selected);
                }
            });

            receiveCustomStock.setOnAction(event ->{
                ProductDto selected = row.getItem();
                if (selected != null) {
                    TextInputDialog stockDialog = new TextInputDialog("1");
                    stockDialog.setTitle("Receive Stock - " + selected.productCode());
                    stockDialog.setHeaderText("Product: " + selected.name() + " (Available stock: " + selected.stockQuantity() + ")");
                    stockDialog.setContentText("Quantity to add:");
                    applyCurrentTheme(stockDialog);

                    stockDialog.showAndWait().ifPresent(quantityString -> {
                        try {
                            int quantityToAdd = Integer.parseInt(quantityString.trim());
                            if (quantityToAdd <= 0) {
                                showAlert("Validation Error", "Quantity must be greater than zero.");
                                return;
                            }
                            ProductDto updated = new ProductDto(
                                    selected.id(),
                                    selected.productCode(),
                                    selected.name(),
                                    selected.unitPrice(),
                                    selected.stockQuantity() + quantityToAdd,
                                    Instant.now()
                            );
                            productDao.upsertAll(java.util.List.of(updated));
                            refreshTable();
                            syncActivityLabel.setText("Added +" + quantityToAdd + " item(s) to stock for " + selected.productCode());

                            CompletableFuture.runAsync(() -> {
                                try {
                                    new SyncHttpClient().receiveStock(selected.id(), quantityToAdd);
                                } catch (Exception ignored) {}
                            });
                        } catch (NumberFormatException ex) {
                            showAlert("Validation Error", "Quantity must be a valid integer");
                        }
                    });
                }
            });

            issueCustomStock.setOnAction(event -> {
                ProductDto selected = row.getItem();
                if (selected != null) {
                    if (selected.stockQuantity() <= 0) {
                        showAlert("Out of stock", "Cannot remove stock because current quantity is 0.");
                        return;
                    }

                    TextInputDialog stockDialog = new TextInputDialog("1");
                    stockDialog.setTitle("Issue Stock - " + selected.productCode());
                    stockDialog.setHeaderText("Product: " + selected.name() + " (Available stock: " + selected.stockQuantity() + ")");
                    stockDialog.setContentText("Quantity to remove:");
                    applyCurrentTheme(stockDialog);

                    stockDialog.showAndWait().ifPresent(quantityString -> {
                        try {
                            int quantityToRemove = Integer.parseInt(quantityString.trim());
                            if (quantityToRemove <= 0) {
                                showAlert("Validation Error", "Quantity must be greater than zero.");
                                return;
                            }
                            if (quantityToRemove > selected.stockQuantity()) {
                                showAlert("Validation Error", "Cannot remove " + quantityToRemove + " items. Only " + selected.stockQuantity() + " available.");
                                return;
                            }

                            ProductDto updated = new ProductDto(
                                    selected.id(),
                                    selected.productCode(),
                                    selected.name(),
                                    selected.unitPrice(),
                                    selected.stockQuantity() - quantityToRemove,
                                    Instant.now()
                            );
                            productDao.upsertAll(java.util.List.of(updated));
                            refreshTable();
                            syncActivityLabel.setText("Removed " + quantityToRemove + " item(s) from stock for " + selected.productCode());

                            CompletableFuture.runAsync(() -> {
                                try {
                                    new SyncHttpClient().issueStock(selected.id(), quantityToRemove);
                                } catch (Exception ignored) {}
                            });
                        } catch (NumberFormatException ex) {
                            showAlert("Validation Error", "Quantity must be a valid integer.");
                        }
                    });
                }
            });

            inventoryMenu.getItems().addAll(editProductItem, receiveCustomStock, issueCustomStock);
            row.setOnContextMenuRequested(event -> {
                if (!row.isEmpty()) {
                    inventoryMenu.show(row, event.getScreenX(), event.getScreenY());
                }
            });
            return row;
        });

        exportCsvButton.setOnAction(e -> {
            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Export Visible Orders to CSV");
            fileChooser.setInitialFileName("orders_export.csv");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("CSV Files (*.csv)", "*.csv"));

            File file = fileChooser.showSaveDialog(stage);
            if (file != null) {
                try {
                    StringBuilder csv = new StringBuilder("Order Number,Customer,Total Amount,ERP Status,Sync Status,Items Count\n");
                    for (LocalOrder order : sortedOrders) {
                        csv.append(String.format("\"%s\",\"%s\",%s,%s,%s,%d\n",
                                order.orderNumber().replace("\"", "\"\""),
                                order.customerName().replace("\"", "\"\""),
                                order.totalAmount().toPlainString(),
                                order.status(),
                                order.syncStatus().name(),
                                order.items() != null ? order.items().size() : 0));
                    }
                    Files.writeString(file.toPath(), csv.toString());
                    syncActivityLabel.setText("Exported " + sortedOrders.size() + " orders to " + file.getName());
                } catch (IOException ex) {
                    showAlert("Export Error", "Failed to save CSV file: " + ex.getMessage());
                }
            }
        });

        generateInvoiceButton.setOnAction(e -> {
            LocalOrder selectedOrder = tableView.getSelectionModel().getSelectedItem();
            if (selectedOrder == null) {
                showAlert("Selection Required", "Please select an order from the table first to generate an invoice.");
                return;
            }

            FileChooser fileChooser = new FileChooser();
            fileChooser.setTitle("Save Invoice PDF");
            fileChooser.setInitialFileName("Invoice_" + selectedOrder.orderNumber() + ".pdf");
            fileChooser.getExtensionFilters().add(new FileChooser.ExtensionFilter("PDF Files (*.pdf)", "*.pdf"));

            File file = fileChooser.showSaveDialog(stage);
            if (file != null) {
                try {
                    var matchingCustomer = customerList.stream()
                            .filter(c -> c.companyName().equalsIgnoreCase(selectedOrder.customerName()))
                            .findFirst();

                    InvoicePdfGenerator.generateInvoice(selectedOrder, matchingCustomer, file);
                    syncActivityLabel.setText("Generated PDF Invoice: " + file.getName());
                } catch (Exception ex) {
                    showAlert("PDF Generation Error", "Failed to generate invoice PDF: " + ex.getMessage());
                }
            }

        });

        sellerSettingsButton.setOnAction(e -> showSellerSettingsDialog());

        // Update detail items table when order selection changes
        Label selectedOrderLabel = new Label("Order items (Select an order above to view or add items):");
        selectedOrderLabel.getStyleClass().add("summary-label");

        tableView.getSelectionModel().selectedItemProperty().addListener((obs, oldSelection, newSelection) -> {
            if (newSelection != null) {
                selectedOrderLabel.setText("Order items for " + newSelection.orderNumber() + ":");
                selectedOrderItemsList.setAll(newSelection.items());
            } else {
                selectedOrderLabel.setText("Order Items (Select an order above to view or add items):");
                selectedOrderItemsList.clear();
            }
        });

        // Order items detail table view
        itemsTableView = new TableView<>();
        itemsTableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        itemsTableView.setPrefHeight(150);

        TableColumn<OrderItemDto, String> colProduct = new TableColumn<>("Product name");
        colProduct.setCellValueFactory(cellData ->
                new SimpleStringProperty(cellData.getValue().productName()));

        TableColumn<OrderItemDto, Integer> colQty = new TableColumn<>("Quantity");
        colQty.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().quantity()));

        TableColumn<OrderItemDto, BigDecimal> colUnitPrice = new TableColumn<>("Unit price");
        colUnitPrice.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().unitPrice()));

        TableColumn<OrderItemDto, BigDecimal> colLineTotal = new TableColumn<>("Line total");
        colLineTotal.setCellValueFactory(cellData ->
                new SimpleObjectProperty<>(cellData.getValue().calculateLineTotal()));

        itemsTableView.getColumns().addAll(colProduct, colQty, colUnitPrice, colLineTotal);
        itemsTableView.setItems(selectedOrderItemsList);

        // Context menu for deleting line items
        itemsTableView.setRowFactory(tv -> {
            TableRow<OrderItemDto> row = new TableRow<>();
            ContextMenu itemMenu = new ContextMenu();
            MenuItem editLineItem = new MenuItem("Edit item");
            MenuItem deleteLineItem = new MenuItem("Delete item");
            deleteLineItem.setStyle("-fx-text-fill: #dc2626;");

            editLineItem.setOnAction(event -> {
                OrderItemDto selectedItem = row.getItem();
                LocalOrder selectedOrder = tableView.getSelectionModel().getSelectedItem();
                if (selectedItem != null && selectedOrder != null) {
                    showEditItemDialog(selectedOrder, selectedItem);
                }
            });

            deleteLineItem.setOnAction(event -> {
                OrderItemDto selectedItem = row.getItem();
                LocalOrder selectedOrder = tableView.getSelectionModel().getSelectedItem();
                if (selectedItem != null && selectedOrder != null && confirmDelete(
                        "Confirm Item Deletion",
                        "Remove '" + selectedItem.productName() + "' from order " + selectedOrder.orderNumber() + "?",
                        "Quantity (" + selectedItem.quantity() + ") will be automatically restored to local inventory."
                )) {
                    orderDao.removeItemFromOrder(selectedOrder.id(), selectedItem);
                    if (selectedItem.productName() != null && selectedItem.productName().contains(" - ")) {
                        String code = selectedItem.productName().split(" - ", 2)[0].trim();
                        productDao.incrementStockByCode(code, selectedItem.quantity());
                    }
                    UUID orderId = selectedOrder.id();
                    refreshTable();
                    orderList.stream()
                            .filter(o -> o.id().equals(orderId))
                            .findFirst()
                            .ifPresent(o -> tableView.getSelectionModel().select(o));
                    syncActivityLabel.setText("Item removed locally (offline).");
                }
            });

            itemMenu.getItems().addAll(editLineItem, deleteLineItem);
            row.setOnContextMenuRequested(event -> {
                if (!row.isEmpty()) {
                    itemMenu.show(row, event.getScreenX(), event.getScreenY());
                }
            });
            return row;
        });

        // Form for adding line items to selected order
        ComboBox<ProductDto> productComboBox = new ComboBox<>(productList);
        productComboBox.setPromptText("Select product from catalog...");
        productComboBox.setPrefWidth(280);

        // Display readable product info in dropdown and button cell
        productComboBox.setCellFactory(lv -> new ListCell<>() {
            @Override
            protected void updateItem(ProductDto item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : String.format("%s - %s (Stock: %d)", item.productCode(), item.name(), item.stockQuantity()));
            }
        });
        productComboBox.setButtonCell(new ListCell<>() {
            @Override
            protected void updateItem(ProductDto item, boolean empty) {
                super.updateItem(item, empty);
                setText(empty || item == null ? null : String.format("%s - %s", item.productCode(), item.name()));
            }
        });

        TextField qtyField = new TextField();
        qtyField.setPromptText("Quantity");
        qtyField.setPrefWidth(80);

        TextField unitPriceField = new TextField();
        unitPriceField.setPromptText("Unit price");
        unitPriceField.setPrefWidth(110);

        // Autofill unit price when a catalog product is selected
        productComboBox.valueProperty().addListener((obs, oldVal, selectedProd) -> {
            if (selectedProd != null) {
                unitPriceField.setText(selectedProd.unitPrice().toPlainString());
                if (qtyField.getText().isBlank()) {
                    qtyField.setText("1");
                }
            }
        });

        Button addItemButton = new Button("Add item to selected order");
        addItemButton.setStyle("-fx-background-color: #4f46e5; -fx-text-fill: white; -fx-font-weight: bold;");

        HBox.setHgrow(productComboBox, Priority.ALWAYS);
        HBox itemFormBox = new HBox(10, productComboBox, qtyField, unitPriceField, addItemButton);
        itemFormBox.setAlignment(Pos.CENTER_LEFT);

        addItemButton.setOnAction(e -> {
            LocalOrder selectedOrder = tableView.getSelectionModel().getSelectedItem();
            if (selectedOrder == null) {
                showAlert("Selection required", "Please select an order from the top table first.");
                return;
            }

            ProductDto selectedProduct = productComboBox.getValue();
            String qtyStr = qtyField.getText().trim();
            String priceStr = unitPriceField.getText().trim();

            if (selectedProduct == null || qtyStr.isEmpty() || priceStr.isEmpty()) {
                showAlert("Form error", "Please select a product and enter quantity and unit price.");
                return;
            }

            try {
                int qty = Integer.parseInt(qtyStr);
                BigDecimal unitPrice = new BigDecimal(priceStr);
                if (qty <= 0 || unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                    showAlert("Validation error", "Quantity must be positive and price cannot be negative.");
                    return;
                }

                if (qty > selectedProduct.stockQuantity()) {
                    showAlert("Insufficient Stock", "Only " + selectedProduct.stockQuantity() + " unit(s) available in stock for " + selectedProduct.productCode() + ".");
                    return;
                }

                String formattedProductName = selectedProduct.productCode() + " - " + selectedProduct.name();
                OrderItemDto newItem = new OrderItemDto(UUID.randomUUID(), formattedProductName, qty, unitPrice);
                orderDao.addItemToOrder(selectedOrder.id(), newItem);
                productDao.decrementStock(selectedProduct.id(), qty);

                productComboBox.setValue(null);
                qtyField.clear();
                unitPriceField.clear();

                UUID selectedId = selectedOrder.id();
                refreshTable();
                // Restore selection to show updated items immediately
                orderList.stream()
                        .filter(o -> o.id().equals(selectedId))
                        .findFirst()
                        .ifPresent(o -> tableView.getSelectionModel().select(o));

                syncActivityLabel.setText("Item added locally (offline).");
            } catch (NumberFormatException ex) {
                showAlert("Validation error", "Quantity must be an integer and unit price must be a valid number.");
            }
        });

        qtyField.setOnAction(e -> addItemButton.fire());
        unitPriceField.setOnAction(e -> addItemButton.fire());

        // Context menu for row editing and deletion
        tableView.setRowFactory(tv -> {
            TableRow<LocalOrder> row = new TableRow<>();
            ContextMenu menu = new ContextMenu();

            MenuItem editItem = new MenuItem("Edit Order");
            MenuItem deleteItem = new MenuItem("Delete Order");
            deleteItem.setStyle("-fx-text-fill: #dc2626;");

            MenuItem compareConflictItem = new MenuItem("Compare conflict details");
            compareConflictItem.setStyle("-fx-text-fill: #7e22ce; -fx-font-weight: bold;");

            compareConflictItem.setOnAction(event -> {
                LocalOrder selected = row.getItem();
                if (selected != null && selected.syncStatus() == SyncStatus.CONFLICT) {
                    showConflictComparisonDialog(selected);
                }
            });

            MenuItem forceLocalItem = new MenuItem("Resolve - force local version");
            MenuItem discardLocalItem = new MenuItem("Resolve - discard local version");
            forceLocalItem.setStyle("-fx-text-fill: #9333ea; -fx-font-weight: bold;");
            discardLocalItem.setStyle("-fx-text-fill: #9333ea; -fx-font-weight: bold;");

            editItem.setOnAction(event -> {
                LocalOrder selected = row.getItem();
                if (selected != null) {
                    showEditDialog(selected);
                }
            });

            deleteItem.setOnAction(event -> {
                LocalOrder selected = row.getItem();
                if (selected != null && confirmDelete(
                        "Confirm Order Deletion",
                        "Delete order " + selected.orderNumber() + "?",
                        "This order will be marked as deleted locally and removed from the server on next sync."
                )) {
                    orderDao.markAsDeleted(selected.id());
                    refreshTable();
                    syncActivityLabel.setText("Order marked as deleted (offline).");
                }
            });

            forceLocalItem.setOnAction(event -> {
                LocalOrder selected = row.getItem();
                if (selected != null && selected.syncStatus() == SyncStatus.CONFLICT) {
                    orderDao.forceLocalUpdate(selected.id(), selected.version() + 2);
                    refreshTable();
                }
            });

            discardLocalItem.setOnAction(event -> {
                LocalOrder selected = row.getItem();
                if (selected != null && selected.syncStatus() == SyncStatus.CONFLICT) {
                    orderDao.markForServerOverwrite(selected.id());
                    refreshTable();
                    triggerSync(false);
                }
            });

            menu.getItems().addAll(editItem, deleteItem, new SeparatorMenuItem(), compareConflictItem, forceLocalItem, discardLocalItem);

            // Dynamically show conflict resolution options only when the row is in CONFLICT status
            menu.setOnShowing(e -> {
                LocalOrder selected = row.getItem();
                boolean isConflict = selected != null && selected.syncStatus() == SyncStatus.CONFLICT;
                compareConflictItem.setVisible(isConflict);
                forceLocalItem.setVisible(isConflict);
                discardLocalItem.setVisible(isConflict);
            });

            row.setOnContextMenuRequested(e -> {
                if (!row.isEmpty()) {
                    menu.show(row, e.getScreenX(), e.getScreenY());
                }
            });

            return row;
        });

        // Order creation action
        addButton.setOnAction(e -> {
            String num = orderNumberField.getText().trim();
            CustomerDto selectedCustomer = customerComboBox.getValue();
            String cust = selectedCustomer != null ? selectedCustomer.companyName() : "";
            String amtStr = amountField.getText().trim();

            if (num.isEmpty() || cust.isEmpty() || amtStr.isEmpty()) {
                showAlert("Form Error", "All fields are required.");
                return;
            }

            try {
                BigDecimal amount = new BigDecimal(amtStr);
                LocalOrder newOrder = new LocalOrder(
                        UUID.randomUUID(),
                        num,
                        cust,
                        amount,
                        "NEW",
                        Instant.now(),
                        1L,
                        SyncStatus.DIRTY_CREATED
                );

                orderDao.insert(newOrder);
                refreshTable();

                orderNumberField.clear();
                customerComboBox.setValue(null);
                amountField.clear();
                syncActivityLabel.setText("Saved locally (offline).");
            } catch (NumberFormatException ex) {
                showAlert("Validation Error", "Amount must be a valid number (e.g., 150.50).");
            }
        });

        orderNumberField.setOnAction(e -> addButton.fire());
        amountField.setOnAction(e -> addButton.fire());

        // Manual sync action
        syncButton.setOnAction(e -> triggerSync(false));

        // Bottom status bar layout (Online/Offline indicator + activity description)
        connectionStatusLabel.setStyle("-fx-font-weight: bold; -fx-font-size: 11px;");
        syncActivityLabel.getStyleClass().add("status-activity-label");

        HBox networkStatusBox = new HBox(6, connectionDot, connectionStatusLabel);
        networkStatusBox.setAlignment(Pos.CENTER_LEFT);

        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);

        HBox statusBar = new HBox(12, networkStatusBox, syncActivityLabel, spacer, backupDbButton, restoreDbButton, syncHistoryButton);
        statusBar.setAlignment(Pos.CENTER_LEFT);
        statusBar.setPadding(new Insets(4, 2, 4, 2));

        // Orders module view
        VBox ordersModuleBox = new VBox(10, formBox, filterBox, actionsBox, tableView, selectedOrderLabel, itemFormBox, itemsTableView);
        VBox.setVgrow(tableView, Priority.ALWAYS);

        // ERP module tabs
        TabPane moduleTabPane = new TabPane();
        Tab ordersTab = new Tab("Sales & Orders", ordersModuleBox);
        ordersTab.setClosable(false);

        VBox inventoryModuleBox = new VBox(10, productFormBox, productFilterBox, productTableView);
        VBox.setVgrow(productTableView, Priority.ALWAYS);

        Tab inventoryTab = new Tab("Product Catalog (Inventory)", inventoryModuleBox);
        inventoryTab.setClosable(false);

        // Customers (CRM) module view
        TextField companyNameField = new TextField();
        companyNameField.setPromptText("Company Name");

        TextField taxIdField = new TextField();
        taxIdField.setPromptText("Tax ID (NIP)");
        taxIdField.setPrefWidth(140);

        TextField emailField = new TextField();
        emailField.setPromptText("E-mail");

        TextField cityField = new TextField();
        cityField.setPromptText("City");
        cityField.setPrefWidth(130);

        Button addCustomerBtn = new Button("Add Customer");
        addCustomerBtn.setStyle("-fx-background-color: #2563eb; -fx-text-fill: white; -fx-font-weight: bold;");

        HBox.setHgrow(companyNameField, Priority.ALWAYS);
        HBox.setHgrow(emailField, Priority.ALWAYS);
        HBox customerFormBox = new HBox(10, companyNameField, taxIdField, emailField, cityField, addCustomerBtn);
        customerFormBox.setPadding(new Insets(10));
        customerFormBox.setAlignment(Pos.CENTER_LEFT);

        // Quick search bar for customers
        TextField customerSearchField = new TextField();
        customerSearchField.setPromptText("Search by company name, Tax ID or city...");
        customerSearchField.setPrefWidth(320);

        Label customerCountLabel = new Label("Total customers: 0");
        customerCountLabel.getStyleClass().add("summary-label");

        Region custSpacer = new Region();
        HBox.setHgrow(custSpacer, Priority.ALWAYS);

        HBox customerFilterBox = new HBox(10, new Label("Search:"), customerSearchField, custSpacer, customerCountLabel);
        customerFilterBox.setPadding(new Insets(4, 10, 4, 10));
        customerFilterBox.setAlignment(Pos.CENTER_LEFT);
        customerFilterBox.getStyleClass().add("filter-bar");

        FilteredList<CustomerDto> filteredCustomers = new FilteredList<>(customerList, c -> true);
        Runnable updateCustomerFilter = () -> {
            String q = customerSearchField.getText() == null ? "" : customerSearchField.getText().trim().toLowerCase();
            filteredCustomers.setPredicate(c -> q.isEmpty()
                    || c.companyName().toLowerCase().contains(q)
                    || c.taxId().toLowerCase().contains(q)
                    || c.city().toLowerCase().contains(q));
            customerCountLabel.setText("Visible customers: " + filteredCustomers.size());
        };

        customerSearchField.textProperty().addListener((obs, oldV, newV) -> updateCustomerFilter.run());
        customerList.addListener((javafx.collections.ListChangeListener<CustomerDto>) c -> updateCustomerFilter.run());

        TableView<CustomerDto> customerTableView = new TableView<>();
        customerTableView.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);

        TableColumn<CustomerDto, String> colCompName = new TableColumn<>("Company Name");
        colCompName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().companyName()));

        TableColumn<CustomerDto, String> colTaxId = new TableColumn<>("Tax ID");
        colTaxId.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().taxId()));

        TableColumn<CustomerDto, String> colEmail = new TableColumn<>("E-mail");
        colEmail.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().email()));

        TableColumn<CustomerDto, String> colCity = new TableColumn<>("City");
        colCity.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().city()));

        customerTableView.getColumns().addAll(colCompName, colTaxId, colEmail, colCity);
        customerTableView.setItems(filteredCustomers);

        // Context menu for editing and deleting customers
        customerTableView.setRowFactory(tableView -> {
            TableRow<CustomerDto> row = new TableRow<>();
            ContextMenu menu = new ContextMenu();

            MenuItem editCustomerItem = new MenuItem("Edit Customer");
            MenuItem deleteCustomerItem = new MenuItem("Delete Customer");
            deleteCustomerItem.setStyle("-fx-text-fill: #dc2626;");

            editCustomerItem.setOnAction(event -> {
                CustomerDto selected = row.getItem();
                if(selected != null) {
                    showEditCustomerDialog(selected);
                }
            });

            deleteCustomerItem.setOnAction(event -> {
                CustomerDto selected = row.getItem();
                if (selected != null && confirmDelete(
                        "Confirm Customer Deletion",
                        "Delete customer '" + selected.companyName() + "'?",
                        "This customer record will be deleted locally and on the server."
                )) {
                    customerDao.deleteById(selected.id());
                    refreshTable();
                    syncActivityLabel.setText("Customer deleted: " + selected.companyName());

                    CompletableFuture.runAsync(() -> {
                        try {
                            new SyncHttpClient().deleteCustomer(selected.id());
                        } catch (Exception ignored) {}
                    });
                }
            });

            menu.getItems().addAll(editCustomerItem, deleteCustomerItem);
            row.setOnContextMenuRequested(event -> {
                if (!row.isEmpty()) {
                    menu.show(row, event.getScreenX(), event.getScreenY());
                }
            });
            return row;
        });



        addCustomerBtn.setOnAction(e -> {
            String comp = companyNameField.getText().trim();
            String tax = taxIdField.getText().trim();
            String mail = emailField.getText().trim();
            String city = cityField.getText().trim();

            if (comp.isEmpty() || tax.isEmpty() || mail.isEmpty() || city.isEmpty()) {
                showAlert("Form Error", "All customer fields are required.");
                return;
            }

            CustomerDto newCustomer = new CustomerDto(UUID.randomUUID(), comp, tax, mail, city, Instant.now());
            customerDao.upsertAll(java.util.List.of(newCustomer));
            refreshTable();

            companyNameField.clear();
            taxIdField.clear();
            emailField.clear();
            cityField.clear();

            // Push new customer to server in background
            CompletableFuture.runAsync(() -> {
                try {
                    new SyncHttpClient().pushCustomer(newCustomer);
                } catch (Exception ignored) {}
            });
            syncActivityLabel.setText("Customer added: " + comp);
        });

        companyNameField.setOnAction(e -> addCustomerBtn.fire());
        taxIdField.setOnAction(e -> addCustomerBtn.fire());
        emailField.setOnAction(e -> addCustomerBtn.fire());
        cityField.setOnAction(e -> addCustomerBtn.fire());

        VBox customersModuleBox = new VBox(10, customerFormBox, customerFilterBox, customerTableView);
        VBox.setVgrow(customerTableView, Priority.ALWAYS);

        Tab customersTab = new Tab("Customers (CRM)", customersModuleBox);
        customersTab.setClosable(false);

        // Dashboard & Analytics module view
        Label kpiRevenueValue = new Label("0.00");
        kpiRevenueValue.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #16a34a;");
        VBox kpiRevenueCard = createKpiCard("Total Revenue", kpiRevenueValue);

        Label kpiOrdersValue = new Label("0");
        kpiOrdersValue.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #2563eb;");
        VBox kpiOrdersCard = createKpiCard("Active Orders", kpiOrdersValue);

        Label kpiCustomersValue = new Label("0");
        kpiCustomersValue.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #7c3aed;");
        VBox kpiCustomersCard = createKpiCard("Customers (CRM)", kpiCustomersValue);

        Label kpiInventoryValue = new Label("0.00");
        kpiInventoryValue.setStyle("-fx-font-size: 20px; -fx-font-weight: bold; -fx-text-fill: #0f766e;");
        VBox kpiInventoryCard = createKpiCard("Inventory Value", kpiInventoryValue);

        HBox kpiCardsBox = new HBox(12, kpiRevenueCard, kpiOrdersCard, kpiCustomersCard, kpiInventoryCard);

        // Orders by ERP status chart
        PieChart statusPieChart = new PieChart();
        statusPieChart.setTitle("Orders by ERP Status");
        statusPieChart.setLegendVisible(true);

        // Top customers revenue bar chart
        CategoryAxis xAxis = new CategoryAxis();
        xAxis.setLabel("Customer");
        NumberAxis yAxis = new NumberAxis();
        yAxis.setLabel("Revenue");

        BarChart<String, Number> topCustomersChart = new BarChart<>(xAxis, yAxis);
        topCustomersChart.setTitle("Top 5 Customers by Revenue");
        topCustomersChart.setLegendVisible(false);
        topCustomersChart.setAnimated(false);

        HBox chartsBox = new HBox(12, statusPieChart, topCustomersChart);
        HBox.setHgrow(statusPieChart, Priority.ALWAYS);
        HBox.setHgrow(topCustomersChart, Priority.ALWAYS);
        VBox.setVgrow(chartsBox, Priority.ALWAYS);

        // Low stock alerts table (< 5 units)
        Label lowStockLabel = new Label("Low Stock Alerts (< 5 units in stock):");
        lowStockLabel.setStyle("-fx-font-weight: bold; -fx-text-fill: #dc2626;");

        ObservableList<ProductDto> lowStockProducts = FXCollections.observableArrayList();
        TableView<ProductDto> lowStockTable = new TableView<>(lowStockProducts);
        lowStockTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        lowStockTable.setPrefHeight(140);

        TableColumn<ProductDto, String> colAlertCode = new TableColumn<>("Product Code");
        colAlertCode.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().productCode()));

        TableColumn<ProductDto, String> colAlertName = new TableColumn<>("Product Name");
        colAlertName.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().name()));

        TableColumn<ProductDto, Integer> colAlertQty = new TableColumn<>("Remaining Stock");
        colAlertQty.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().stockQuantity()));
        colAlertQty.setCellFactory(column -> new TableCell<>() {
            @Override
            protected void updateItem(Integer qty, boolean empty) {
                super.updateItem(qty, empty);
                if (empty || qty == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(String.valueOf(qty));
                    setStyle(qty == 0
                            ? "-fx-text-fill: #dc2626; -fx-font-weight: bold;"
                            : "-fx-text-fill: #ea580c; -fx-font-weight: bold;");
                }
            }
        });

        lowStockTable.getColumns().addAll(colAlertCode, colAlertName, colAlertQty);

        dashboardRefresher = () -> {
            BigDecimal totalRevenue = orderList.stream()
                    .map(LocalOrder::totalAmount)
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            BigDecimal inventoryValue = productList.stream()
                    .map(p -> p.unitPrice().multiply(BigDecimal.valueOf(p.stockQuantity())))
                    .reduce(BigDecimal.ZERO, BigDecimal::add);

            kpiRevenueValue.setText(totalRevenue.toPlainString());
            kpiOrdersValue.setText(String.valueOf(orderList.size()));
            kpiCustomersValue.setText(String.valueOf(customerList.size()));
            kpiInventoryValue.setText(inventoryValue.toPlainString());

            // Update pie chart
            Map<String, Long> countsByStatus = orderList.stream()
                    .collect(Collectors.groupingBy(LocalOrder::status, Collectors.counting()));
            ObservableList<PieChart.Data> pieData = FXCollections.observableArrayList();
            countsByStatus.forEach((status, count) ->
                    pieData.add(new PieChart.Data(status + " (" + count + ")", count)));
            statusPieChart.setData(pieData);

            // Update top 5 customers bar chart
            Map<String, BigDecimal> revenueByCustomer = orderList.stream()
                    .collect(Collectors.groupingBy(
                            LocalOrder::customerName,
                            Collectors.reducing(BigDecimal.ZERO, LocalOrder::totalAmount, BigDecimal::add)
                    ));

            XYChart.Series<String, Number> series = new XYChart.Series<>();
            revenueByCustomer.entrySet().stream()
                    .sorted(Map.Entry.comparingByValue(Comparator.reverseOrder()))
                    .limit(5)
                    .forEach(entry -> series.getData().add(new XYChart.Data<>(entry.getKey(), entry.getValue())));
            topCustomersChart.getData().setAll(List.of(series));

            // Update low stock alerts
            lowStockProducts.setAll(productList.stream()
                    .filter(p -> p.stockQuantity() < 5)
                    .sorted(Comparator.comparingInt(ProductDto::stockQuantity))
                    .toList());
        };

        VBox dashboardModuleBox = new VBox(12, kpiCardsBox, chartsBox, lowStockLabel, lowStockTable);
        dashboardModuleBox.setPadding(new Insets(10));

        Tab dashboardTab = new Tab("Dashboard & Analytics", dashboardModuleBox);
        dashboardTab.setClosable(false);

        moduleTabPane.getTabs().addAll(ordersTab, inventoryTab, customersTab, dashboardTab);

        tableView.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DELETE) {
                LocalOrder selected = tableView.getSelectionModel().getSelectedItem();
                if (selected != null && confirmDelete(
                        "Confirm Order Deletion",
                        "Delete order " + selected.orderNumber() + "?",
                        "This order will be marked as deleted locally and removed from the server on next sync."
                )) {
                    orderDao.markAsDeleted(selected.id());
                    refreshTable();
                    syncActivityLabel.setText("Order marked as deleted (offline).");
                }
            }
        });

        itemsTableView.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.DELETE) {
                OrderItemDto selectedItem = itemsTableView.getSelectionModel().getSelectedItem();
                LocalOrder selectedOrder = tableView.getSelectionModel().getSelectedItem();
                if (selectedItem != null && selectedOrder != null && confirmDelete(
                        "Confirm Item Deletion",
                        "Remove '" + selectedItem.productName() + "' from order " + selectedOrder.orderNumber() + "?",
                        "Quantity (" + selectedItem.quantity() + ") will be automatically restored to local inventory."
                )) {
                    orderDao.removeItemFromOrder(selectedOrder.id(), selectedItem);
                    if (selectedItem.productName() != null && selectedItem.productName().contains(" - ")) {
                        String code = selectedItem.productName().split(" - ", 2)[0].trim();
                        productDao.incrementStockByCode(code, selectedItem.quantity());
                    }
                    UUID orderId = selectedOrder.id();
                    refreshTable();
                    orderList.stream()
                            .filter(o -> o.id().equals(orderId))
                            .findFirst()
                            .ifPresent(o -> tableView.getSelectionModel().select(o));
                    syncActivityLabel.setText("Item removed locally (offline).");
                }
            }
        });

        // Main layout container
        VBox root = new VBox(10, moduleTabPane, statusBar);
        root.setPadding(new Insets(10));
        VBox.setVgrow(moduleTabPane, Priority.ALWAYS);

        mainScene = new Scene(root, 1180, 720);
        stage.setMinWidth(980);
        stage.setMinHeight(640);
        mainScene.setOnKeyPressed(event -> {
            if (event.getCode() == KeyCode.F5) {
                triggerSync(false);
            } else if (event.isControlDown() && event.getCode() == KeyCode.F) {
                showQuickSearchDialog(moduleTabPane, ordersTab, inventoryTab, customersTab,
                        productTableView, customerTableView);
            }
        });

        stage.setScene(mainScene);
        stage.show();

        applyTheme(mainScene, isDarkMode[0]);
        themeToggleButton.setOnAction(e -> {
            isDarkMode[0] = !isDarkMode[0];
            uiPrefs.putBoolean("darkMode", isDarkMode[0]);
            themeToggleButton.setText(isDarkMode[0] ? "Light Mode" : "Dark Mode");
            applyTheme(mainScene, isDarkMode[0]);
        });

        // Load persisted orders and products from the local SQLite database
        refreshTable();

        // Start background auto-sync every 10 seconds (initial delay: 2 seconds)
        autoSyncScheduler.scheduleWithFixedDelay(() -> triggerSync(true), 2, 10, TimeUnit.SECONDS);
    }

    private void triggerSync(boolean isBackground) {
        if (!isSyncing.compareAndSet(false, true)) {
            return; // Skip cycle if another synchronization is already running
        }

        if (!isBackground) {
            syncActivityLabel.setText("Synchronizing with server...");
        }

        CompletableFuture.supplyAsync(() -> {
            try {
                return syncCoordinator.performFullSync();
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }).thenAccept(result -> Platform.runLater(() -> {
            setConnectionState(true);
            LocalOrder previousSelection = tableView.getSelectionModel().getSelectedItem();
            refreshTable();
            if (previousSelection != null) {
                orderList.stream()
                        .filter(o -> o.id().equals(previousSelection.id()))
                        .findFirst()
                        .ifPresent(o -> tableView.getSelectionModel().select(o));
            }
            isSyncing.set(false);

            if (result.pushedCount() > 0 || result.pulledCount() > 0 || !isBackground) {
                syncActivityLabel.setText(String.format("Last sync: %02d:%02d:%02d (Pushed: %d, Pulled: %d)",
                        LocalTime.now().getHour(),
                        LocalTime.now().getMinute(),
                        LocalTime.now().getSecond(),
                        result.pushedCount(), result.pulledCount()));
            }

            String triggerType = isBackground ? "AUTO" : "MANUAL";
            if (result.pushedCount() > 0 || result.pulledCount() > 0 || !isBackground) {
                syncLogDao.insertLog(
                        triggerType,
                        "SUCCESS",
                        result.pushedCount(),
                        result.pulledCount(),
                        "Synchronization completed successfully"
                );
            }
        })).exceptionally(throwable -> {
            Platform.runLater(() -> {
                setConnectionState(false);
                isSyncing.set(false);
                syncActivityLabel.setText("Server unreachable. Working in offline mode.");

                if (!isBackground) {
                    showAlert("Sync Error", "Could not reach server: " + throwable.getCause().getMessage());
                }

                if (!isBackground) {
                    String errMsg = throwable.getCause() != null ? throwable.getCause().getMessage() : throwable.getMessage();
                    syncLogDao.insertLog("MANUAL", "FAILED", 0, 0, errMsg);
                }
            });
            return null;
        });
    }

    private void setConnectionState(boolean isOnline) {
        if (isOnline) {
            connectionDot.setFill(Color.web("#16a34a"));
            connectionStatusLabel.setText("Online");
            connectionStatusLabel.setStyle("-fx-text-fill: #16a34a; -fx-font-weight: bold; -fx-font-size: 11px;");
        } else {
            connectionDot.setFill(Color.web("#dc2626"));
            connectionStatusLabel.setText("Offline");
            connectionStatusLabel.setStyle("-fx-text-fill: #dc2626; -fx-font-weight: bold; -fx-font-size: 11px;");
        }
    }

    @Override
    public void stop() {
        // Shutdown background scheduler gracefully on window close
        autoSyncScheduler.shutdownNow();
    }

    private void refreshTable() {
        orderList.setAll(orderDao.findAllActive());
        productList.setAll(productDao.findAll());
        customerList.setAll(customerDao.findAll());
        dashboardRefresher.run();
    }

    private void showAlert(String title, String message) {
        Alert alert = new Alert(Alert.AlertType.WARNING);
        alert.setTitle(title);
        alert.setHeaderText(null);
        alert.setContentText(message);
        applyCurrentTheme(alert);
        alert.showAndWait();
    }

    private boolean confirmDelete(String title, String header, String content) {
        Alert confirm = new Alert(Alert.AlertType.CONFIRMATION);
        confirm.setTitle(title);
        confirm.setHeaderText(header);
        confirm.setContentText(content);
        applyCurrentTheme(confirm);
        return confirm.showAndWait().orElse(ButtonType.CANCEL) == ButtonType.OK;
    }

    private void showEditDialog(LocalOrder order) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Edit Order - " + order.orderNumber());
        dialog.setHeaderText("Modify order details (saved locally in SQLite)");

        ButtonType saveButtonType = new ButtonType("Save Changes", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        TextField customerField = new TextField(order.customerName());
        TextField amountField = new TextField(order.totalAmount().toPlainString());

        ComboBox<String> statusBox = new ComboBox<>();
        statusBox.getItems().addAll("NEW", "IN_PROGRESS", "COMPLETED", "CANCELLED");
        statusBox.setValue(order.status());

        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.getChildren().addAll(
                new Label("Customer Name:"), customerField,
                new Label("Total Amount:"), amountField,
                new Label("ERP Status:"), statusBox
        );

        dialog.getDialogPane().setContent(content);
        applyCurrentTheme(dialog);

        dialog.showAndWait().ifPresent(response -> {
            if (response == saveButtonType) {
                try {
                    String cust = customerField.getText().trim();
                    BigDecimal amt = new BigDecimal(amountField.getText().trim());
                    String status = statusBox.getValue();

                    if (cust.isEmpty()) {
                        showAlert("Validation Error", "Customer name cannot be empty.");
                        return;
                    }

                    orderDao.update(order.id(), cust, amt, status);
                    refreshTable();
                } catch (NumberFormatException e) {
                    showAlert("Validation Error", "Amount must be a valid number.");
                }
            }
        });
    }

    private void showEditItemDialog(LocalOrder parentOrder, OrderItemDto item) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Edit item - " + item.productName());
        dialog.setHeaderText("Modify line item for order: " + parentOrder.orderNumber());

        ButtonType saveButtonType = new ButtonType("Save changes", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        TextField productField = new TextField(item.productName());
        productField.setEditable(false);
        TextField quantityField = new TextField(String.valueOf(item.quantity()));
        TextField unitPriceField = new TextField(item.unitPrice().toPlainString());

        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.getChildren().addAll(
                new Label("Product name:"), productField,
                new Label("Quantity:"), quantityField,
                new Label("Unit price:"), unitPriceField
        );

        dialog.getDialogPane().setContent(content);
        applyCurrentTheme(dialog);

        dialog.showAndWait().ifPresent(response -> {
            if (response == saveButtonType) {
                try {
                    String product = productField.getText().trim();
                    int quantity = Integer.parseInt(quantityField.getText().trim());
                    BigDecimal unitPrice = new BigDecimal(unitPriceField.getText().trim());

                    if (product.isEmpty() || quantity <= 0 || unitPrice.compareTo(BigDecimal.ZERO) < 0) {
                        showAlert("Validation Error", "Product name is required, quantity must be positive and price cannot be negative.");
                        return;
                    }

                    int quantityDelta = quantity - item.quantity();

                    // Validate available stock when increasing line item quantity
                    if (quantityDelta > 0 && product.contains(" - ")) {
                        String code = product.split(" - ", 2)[0].trim();
                        var matchingProduct = productList.stream()
                                .filter(p -> p.productCode().equalsIgnoreCase(code))
                                .findFirst();

                        if (matchingProduct.isPresent() && quantityDelta > matchingProduct.get().stockQuantity()) {
                            showAlert("Insufficient Stock",
                                    "Cannot increase quantity by " + quantityDelta + ". \nOnly "
                                            + matchingProduct.get().stockQuantity() + " additional unit(s) available in stock for " + code + ".");
                            return;
                        }
                    }

                    OrderItemDto updatedItem = new OrderItemDto(item.id(), product, quantity, unitPrice);
                    orderDao.updateItemInOrder(parentOrder.id(), item, updatedItem);

                    if (quantityDelta != 0 && product.contains(" - ")) {
                        String code = product.split(" - ", 2)[0].trim();
                        productDao.incrementStockByCode(code, -quantityDelta);
                    }

                    UUID orderId = parentOrder.id();
                    refreshTable();
                    orderList.stream()
                            .filter(o -> o.id().equals(orderId))
                            .findFirst()
                            .ifPresent(o -> tableView.getSelectionModel().select(o));

                    syncActivityLabel.setText("Item updated locally (offline).");
                } catch (NumberFormatException e) {
                    showAlert("Validation Error", "Quantity must be an integer and unit price must be a valid number.");
                }
            }
        });
    }

    private void showConflictComparisonDialog(LocalOrder localOrder) {
        syncActivityLabel.setText("Fetching server version for conflict comparison...");

        CompletableFuture.supplyAsync(() -> {
            try {
                return new SyncHttpClient().fetchServerOrderById(localOrder.id());
            } catch (Exception ex) {
                throw new RuntimeException(ex);
            }
        }).thenAccept(serverOrderOpt -> Platform.runLater(() -> {
            syncActivityLabel.setText("Ready");

            if (serverOrderOpt.isEmpty()) {
                showAlert("Conflict Details", "Order no longer exists on the server (it may have been deleted remotely).");
                return;
            }

            OrderDto serverOrder = serverOrderOpt.get();

            Dialog<ButtonType> dialog = new Dialog<>();
            dialog.setTitle("Conflict Comparison - " + localOrder.orderNumber());
            dialog.setHeaderText("Compare your local changes with the central server version");

            ButtonType keepLocalBtn = new ButtonType("Force Local Version", ButtonBar.ButtonData.LEFT);
            ButtonType keepServerBtn = new ButtonType("Discard Local (Accept Server)", ButtonBar.ButtonData.RIGHT);
            dialog.getDialogPane().getButtonTypes().addAll(keepLocalBtn, keepServerBtn, ButtonType.CANCEL);

            GridPane grid = new GridPane();
            grid.setHgap(20);
            grid.setVgap(10);
            grid.setPadding(new Insets(15));

            Label headerField = new Label("Field");
            Label headerLocal = new Label("Local (SQLite)");
            Label headerServer = new Label("Server (PostgreSQL)");
            headerField.setStyle("-fx-font-weight: bold;");
            headerLocal.setStyle("-fx-font-weight: bold; -fx-text-fill: #2563eb;");
            headerServer.setStyle("-fx-font-weight: bold; -fx-text-fill: #16a34a;");

            grid.addRow(0, headerField, headerLocal, headerServer);
            grid.addRow(1, new Label("Customer:"), new Label(localOrder.customerName()), new Label(serverOrder.customerName()));
            grid.addRow(2, new Label("Total Amount:"), new Label(localOrder.totalAmount().toPlainString()), new Label(serverOrder.totalAmount().toPlainString()));
            grid.addRow(3, new Label("ERP Status:"), new Label(localOrder.status()), new Label(serverOrder.status()));
            grid.addRow(4, new Label("Version:"), new Label(String.valueOf(localOrder.version())), new Label(String.valueOf(serverOrder.version())));
            grid.addRow(5, new Label("Items Count:"),
                    new Label(String.valueOf(localOrder.items() != null ? localOrder.items().size() : 0)),
                    new Label(String.valueOf(serverOrder.items() != null ? serverOrder.items().size() : 0)));

            dialog.getDialogPane().setContent(grid);
            applyCurrentTheme(dialog);

            dialog.showAndWait().ifPresent(response -> {
                if (response == keepLocalBtn) {
                    orderDao.forceLocalUpdate(localOrder.id(), serverOrder.version() + 1);
                    refreshTable();
                } else if (response == keepServerBtn) {
                    orderDao.markForServerOverwrite(localOrder.id());
                    refreshTable();
                    triggerSync(false);
                }
            });
        })).exceptionally(throwable -> {
            Platform.runLater(() -> {
                syncActivityLabel.setText("Failed to fetch server details.");
                showAlert("Connection Error", "Could not fetch server version: " + throwable.getCause().getMessage());
            });
            return null;
        });
    }

    private void showEditCustomerDialog(CustomerDto customer) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Edit customer: " + customer.companyName());
        dialog.setHeaderText("Modify customer details");

        ButtonType saveButtonType = new ButtonType("Save Changes", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        TextField companyField = new TextField(customer.companyName());
        TextField taxField = new TextField(customer.taxId());
        TextField mailField = new TextField(customer.email());
        TextField cityField = new TextField(customer.city());

        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.getChildren().addAll(
                new Label("Company Name:"), companyField,
                new Label("Tax ID (NIP):"), taxField,
                new Label("E-mail:"), mailField,
                new Label("City:"), cityField
        );

        dialog.getDialogPane().setContent(content);
        applyCurrentTheme(dialog);

        dialog.showAndWait().ifPresent(response -> {
            if (response == saveButtonType) {
                String company = companyField.getText().trim();
                String tax = taxField.getText().trim();
                String mail = mailField.getText().trim();
                String city = cityField.getText().trim();

                if (company.isEmpty() || tax.isEmpty() || mail.isEmpty() || city.isEmpty()) {
                    showAlert("Validation Error", "All customer fields are required");
                    return;
                }

                CustomerDto updated = new CustomerDto(customer.id(), company, tax, mail, city, Instant.now());
                customerDao.upsertAll(java.util.List.of(updated));
                refreshTable();
                syncActivityLabel.setText("Customer updated: " + company);

                CompletableFuture.runAsync(() -> {
                    try {
                        new SyncHttpClient().pushCustomer(updated);
                    } catch (Exception ignored) {}
                });
            }
        });
    }

    private void showEditProductDialog(ProductDto product) {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Edit Product - " + product.productCode());
        dialog.setHeaderText("Modify product details in catalog");

        ButtonType saveButtonType = new ButtonType("Save Changes", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        TextField codeField = new TextField(product.productCode());
        TextField nameField = new TextField(product.name());
        TextField priceField = new TextField(product.unitPrice().toPlainString());
        TextField stockField = new TextField(String.valueOf(product.stockQuantity()));

        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.getChildren().addAll(
                new Label("Product Code:"), codeField,
                new Label("Product Name:"), nameField,
                new Label("Unit Price:"), priceField,
                new Label("Stock Quantity:"), stockField
        );

        dialog.getDialogPane().setContent(content);
        applyCurrentTheme(dialog);

        dialog.showAndWait().ifPresent(response -> {
            if (response == saveButtonType) {
                String code = codeField.getText().trim();
                String name = nameField.getText().trim();
                String priceString = priceField.getText().trim();
                String stockString = stockField.getText().trim();

                if (code.isEmpty() || name.isEmpty() || priceString.isEmpty() || stockString.isEmpty()) {
                    showAlert("Validation Error", "All product fields are required.");
                    return;
                }

                try {
                    BigDecimal unitPrice = new BigDecimal(priceString);
                    int stockQuantity = Integer.parseInt(stockString);

                    if (unitPrice.compareTo(BigDecimal.ZERO) < 0 || stockQuantity < 0) {
                        showAlert("Validation Error", "Price and stock cannot be negative.");
                        return;
                    }

                    ProductDto updated = new ProductDto(product.id(), code, name, unitPrice, stockQuantity, Instant.now());
                    productDao.upsertAll(java.util.List.of(updated));
                    refreshTable();
                    syncActivityLabel.setText("Product updated: " + code);

                    CompletableFuture.runAsync(() -> {
                        try {
                            new SyncHttpClient().pushProduct(updated);
                        } catch (Exception ignored) {}
                    });
                } catch (NumberFormatException ex) {
                    showAlert("Validation Error", "Price must be a valid decimal and stock must be an integer.");
                }
            }
        });
    }

    private void showSellerSettingsDialog() {
        java.util.prefs.Preferences prefs = java.util.prefs.Preferences.userNodeForPackage(InvoicePdfGenerator.class);

        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Company Profile (Seller Info)");
        dialog.setHeaderText("Configure seller details printed on generated PDF invoices");

        ButtonType saveButtonType = new ButtonType("Save Profile", ButtonBar.ButtonData.OK_DONE);
        dialog.getDialogPane().getButtonTypes().addAll(saveButtonType, ButtonType.CANCEL);

        TextField nameField = new TextField(prefs.get("sellerName", "Offline-First Sync ERP Sp. z o. o."));
        TextField taxIdField = new TextField(prefs.get("sellerTaxId", "PL-525-000-11-22"));
        TextField addressField = new TextField(prefs.get("sellerAddress", "ul. Technologiczna 12, 59-220 Legnica"));
        TextField emailField = new TextField(prefs.get("sellerEmail", "billing@sync-erp.local"));

        VBox content = new VBox(10);
        content.setPadding(new Insets(15));
        content.getChildren().addAll(
                new Label("Company Name:"), nameField,
                new Label("Tax ID (NIP):"), taxIdField,
                new Label("Address:"), addressField,
                new Label("E-mail:"), emailField
        );

        dialog.getDialogPane().setContent(content);
        applyCurrentTheme(dialog);

        dialog.showAndWait().ifPresent(response -> {
            if (response == saveButtonType) {
                prefs.put("sellerName", nameField.getText().trim());
                prefs.put("sellerTaxId", taxIdField.getText().trim());
                prefs.put("sellerAddress", addressField.getText().trim());
                prefs.put("sellerEmail", emailField.getText().trim());
                syncActivityLabel.setText("Updated seller profile for PDF invoices.");
            }
        });
    }

    private VBox createKpiCard(String title, Label valueLabel) {
        Label titleLabel = new Label(title);
        titleLabel.getStyleClass().add("kpi-title");

        VBox card = new VBox(4, titleLabel, valueLabel);
        card.setPadding(new Insets(12));
        card.getStyleClass().add("kpi-card");
        HBox.setHgrow(card, Priority.ALWAYS);
        return card;
    }

    private void applyTheme(Scene scene, boolean darkMode) {
        scene.getStylesheets().clear();
        String lightCss = """
                .filter-bar {
                    -fx-background-color: #f3f4f6;
                    -fx-background-radius: 6;
                }
                .summary-label {
                    -fx-font-weight: bold;
                    -fx-text-fill: #1f2937;
                }
                .status-activity-label {
                    -fx-text-fill: #4b5563;
                    -fx-font-size: 11px;
                }
                .kpi-card {
                    -fx-background-color: #f9fafb;
                    -fx-border-color: #e5e7eb;
                    -fx-border-radius: 8;
                    -fx-background-radius: 8;
                }
                .kpi-title {
                    -fx-font-size: 12px;
                    -fx-text-fill: #6b7280;
                    -fx-font-weight: bold;
                }
                """;

        String darkCss = """
                .root {
                    -fx-base: #1f2937;
                    -fx-background: #111827;
                    -fx-control-inner-background: #1f2937;
                    -fx-control-inner-background-alt: #17202e;
                    -fx-text-background-color: #f9fafb;
                    -fx-text-fill: #f9fafb;
                    -fx-prompt-text-fill: #9ca3af;
                }
                .label, .check-box, .radio-button {
                    -fx-text-fill: #f3f4f6;
                }
                .text-field, .text-area, .combo-box .list-cell {
                    -fx-text-fill: #f9fafb;
                    -fx-prompt-text-fill: #9ca3af;
                }
                .table-view, .tab-pane, .dialog-pane {
                    -fx-background-color: #1f2937;
                    -fx-border-color: #374151;
                }
                .table-view .column-header .label {
                    -fx-text-fill: #f9fafb;
                    -fx-font-weight: bold;
                }
                .table-view .column-header, .table-view .column-header-background .filler {
                    -fx-background-color: #111827;
                }
                .table-row-cell, .table-cell {
                    -fx-text-fill: #f3f4f6;
                }
                .table-row-cell:selected {
                    -fx-background-color: #2563eb;
                }
                .table-row-cell:selected .table-cell {
                    -fx-text-fill: #ffffff;
                }
                .tab .tab-label {
                    -fx-text-fill: #e5e7eb;
                }
                .tab:selected .tab-label {
                    -fx-text-fill: #ffffff;
                    -fx-font-weight: bold;
                }
                .chart-plot-background {
                    -fx-background-color: #1f2937;
                }
                .chart-title, .axis-label, .chart-legend, .chart-legend-item {
                    -fx-text-fill: #f9fafb;
                }
                .axis {
                    -fx-tick-label-fill: #e5e7eb;
                }
                .filter-bar {
                    -fx-background-color: #1f2937;
                    -fx-border-color: #374151;
                    -fx-border-radius: 6;
                    -fx-background-radius: 6;
                }
                .summary-label {
                    -fx-font-weight: bold;
                    -fx-text-fill: #f3f4f6;
                }
                .status-activity-label {
                    -fx-text-fill: #9ca3af;
                    -fx-font-size: 11px;
                }
                .kpi-card {
                    -fx-background-color: #1f2937;
                    -fx-border-color: #374151;
                    -fx-border-radius: 8;
                    -fx-background-radius: 8;
                }
                .kpi-title {
                    -fx-font-size: 12px;
                    -fx-text-fill: #9ca3af;
                    -fx-font-weight: bold;
                }
                """;

        String css = darkMode ? darkCss : lightCss;
        String encoded = java.util.Base64.getEncoder()
                .encodeToString(css.getBytes(java.nio.charset.StandardCharsets.UTF_8));
        scene.getStylesheets().add("data:text/css;base64," + encoded);
    }

    private void applyCurrentTheme(Dialog<?> dialog) {
        if (mainScene != null && !mainScene.getStylesheets().isEmpty()) {
            dialog.getDialogPane().getStylesheets().setAll(mainScene.getStylesheets());
        }
    }

    private void showSyncHistoryDialog() {
        Dialog<ButtonType> dialog = new Dialog<>();
        dialog.setTitle("Sync & Audit Log Viewer");
        dialog.setHeaderText("Local synchronization history (last 100 events)");

        ButtonType clearButtonType = new ButtonType("Clear Logs", ButtonBar.ButtonData.LEFT);
        dialog.getDialogPane().getButtonTypes().addAll(clearButtonType, ButtonType.CLOSE);

        ObservableList<SyncLogEntry> logItems = FXCollections.observableArrayList(syncLogDao.findRecent(100));
        TableView<SyncLogEntry> logTable = new TableView<>(logItems);
        logTable.setColumnResizePolicy(TableView.CONSTRAINED_RESIZE_POLICY);
        logTable.setPrefSize(760, 380);

        TableColumn<SyncLogEntry, String> colTime = new TableColumn<>("Timestamp");
        colTime.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().timestamp()));

        TableColumn<SyncLogEntry, String> colTrigger = new TableColumn<>("Trigger");
        colTrigger.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().triggerType()));

        TableColumn<SyncLogEntry, String> colStatus = new TableColumn<>("Status");
        colStatus.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().status()));
        colStatus.setCellFactory(col -> new TableCell<>() {
            @Override
            protected void updateItem(String status, boolean empty) {
                super.updateItem(status, empty);
                if (empty || status == null) {
                    setText(null);
                    setStyle("");
                } else {
                    setText(status);
                    setStyle("SUCCESS".equals(status)
                            ? "-fx-text-fill: #16a34a; -fx-font-weight: bold;"
                            : "-fx-text-fill: #dc2626; -fx-font-weight: bold;");
                }
            }
        });

        TableColumn<SyncLogEntry, Integer> colPushed = new TableColumn<>("Pushed");
        colPushed.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().pushedCount()));

        TableColumn<SyncLogEntry, Integer> colPulled = new TableColumn<>("Pulled");
        colPulled.setCellValueFactory(c -> new SimpleObjectProperty<>(c.getValue().pulledCount()));

        TableColumn<SyncLogEntry, String> colDetails = new TableColumn<>("Details");
        colDetails.setCellValueFactory(c -> new SimpleStringProperty(c.getValue().details()));

        logTable.getColumns().addAll(colTime, colTrigger, colStatus, colPushed, colPulled, colDetails);

        Button clearBtn = (Button) dialog.getDialogPane().lookupButton(clearButtonType);
        clearBtn.addEventFilter(javafx.event.ActionEvent.ACTION, event -> {
            syncLogDao.clearAll();
            logItems.clear();
            event.consume(); // Keep dialog open after clearing
        });

        dialog.getDialogPane().setContent(logTable);
        applyCurrentTheme(dialog);
        dialog.showAndWait();
    }

    private void showQuickSearchDialog(TabPane tabPane, Tab ordersTab, Tab inventoryTab, Tab customersTab,
                                       TableView<ProductDto> productTable, TableView<CustomerDto> customerTable) {
        Dialog<Void> dialog = new Dialog<>();
        dialog.setTitle("Quick Search (Ctrl+F)");
        dialog.setHeaderText("Search across orders, products, and customers");
        dialog.getDialogPane().getButtonTypes().add(ButtonType.CLOSE);

        TextField queryField = new TextField();
        queryField.setPromptText("Type order number, product code, customer name, Tax ID...");

        record SearchHit(String type, String label, Runnable navigateAction) {
            @Override
            public String toString() {
                return "[" + type + "] " + label;
            }
        }

        ObservableList<SearchHit> results = FXCollections.observableArrayList();
        ListView<SearchHit> resultsList = new ListView<>(results);
        resultsList.setPrefSize(520, 260);

        Runnable runSearch = () -> {
            String q = queryField.getText() == null ? "" : queryField.getText().trim().toLowerCase();
            results.clear();
            if (q.isEmpty()) return;

            orderList.stream()
                    .filter(o -> o.orderNumber().toLowerCase().contains(q)
                            || o.customerName().toLowerCase().contains(q))
                    .limit(10)
                    .forEach(o -> results.add(new SearchHit("ORDER",
                            o.orderNumber() + " — " + o.customerName() + " (" + o.totalAmount().toPlainString() + ")",
                            () -> {
                                tabPane.getSelectionModel().select(ordersTab);
                                tableView.getSelectionModel().select(o);
                                tableView.scrollTo(o);
                            })));

            productList.stream()
                    .filter(p -> p.productCode().toLowerCase().contains(q)
                            || p.name().toLowerCase().contains(q))
                    .limit(10)
                    .forEach(p -> results.add(new SearchHit("PRODUCT",
                            p.productCode() + " — " + p.name() + " (Stock: " + p.stockQuantity() + ")",
                            () -> {
                                tabPane.getSelectionModel().select(inventoryTab);
                                productTable.getSelectionModel().select(p);
                                productTable.scrollTo(p);
                            })));

            customerList.stream()
                    .filter(c -> c.companyName().toLowerCase().contains(q)
                            || c.taxId().toLowerCase().contains(q)
                            || c.city().toLowerCase().contains(q))
                    .limit(10)
                    .forEach(c -> results.add(new SearchHit("CUSTOMER",
                            c.companyName() + " — " + c.taxId() + " (" + c.city() + ")",
                            () -> {
                                tabPane.getSelectionModel().select(customersTab);
                                customerTable.getSelectionModel().select(c);
                                customerTable.scrollTo(c);
                            })));

            if (!results.isEmpty()) {
                resultsList.getSelectionModel().selectFirst();
            }
        };

        queryField.textProperty().addListener((obs, oldV, newV) -> runSearch.run());

        Runnable openSelected = () -> {
            SearchHit hit = resultsList.getSelectionModel().getSelectedItem();
            if (hit != null) {
                hit.navigateAction().run();
                dialog.close();
            }
        };

        queryField.setOnAction(e -> openSelected.run());
        queryField.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.DOWN && !results.isEmpty()) {
                int nextIndex = Math.min(resultsList.getSelectionModel().getSelectedIndex() + 1, results.size() - 1);
                resultsList.getSelectionModel().select(nextIndex);
                resultsList.scrollTo(nextIndex);
                e.consume();
            } else if (e.getCode() == KeyCode.UP && !results.isEmpty()) {
                int prevIndex = Math.max(resultsList.getSelectionModel().getSelectedIndex() - 1, 0);
                resultsList.getSelectionModel().select(prevIndex);
                resultsList.scrollTo(prevIndex);
                e.consume();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                dialog.close();
                e.consume();
            }
        });

        resultsList.setOnMouseClicked(e -> {
            if (e.getClickCount() == 2) openSelected.run();
        });
        resultsList.setOnKeyPressed(e -> {
            if (e.getCode() == KeyCode.ENTER) {
                openSelected.run();
            } else if (e.getCode() == KeyCode.ESCAPE) {
                dialog.close();
                e.consume();
            }
        });

        VBox box = new VBox(10, queryField, resultsList);
        box.setPadding(new Insets(12));
        dialog.getDialogPane().setContent(box);
        applyCurrentTheme(dialog);

        Platform.runLater(queryField::requestFocus);
        dialog.showAndWait();
    }

    public static void main(String[] args) {
        launch(args);
    }
}