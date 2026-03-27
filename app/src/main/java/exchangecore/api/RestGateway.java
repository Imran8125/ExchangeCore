package exchangecore.api;

import exchangecore.disruptor.SequencerService;
import exchangecore.domain.OrderCommand;
import exchangecore.domain.OrderType;
import io.javalin.Javalin;
import io.javalin.http.HttpStatus;
import io.javalin.websocket.WsContext;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The API Gateway for the ExchangeCore.
 * Exposes REST endpoints to submit and cancel orders.
 */
public class RestGateway {

    private final Javalin app;
    private final SequencerService sequencerService;

    private static final Set<WsContext> connectedClients = ConcurrentHashMap.newKeySet();

    public RestGateway(int port, SequencerService sequencerService) {
        this.sequencerService = sequencerService;
        this.app = Javalin.create(config -> {
            config.showJavalinBanner = false;
            config.staticFiles.add("/public", io.javalin.http.staticfiles.Location.CLASSPATH);
        });

        setupRoutes();
        app.start(port);
    }

    private void setupRoutes() {
        // Authenticate all /api/orders routes but allow ws
        app.before("/api/orders/*", MockAuthenticator::authenticate);

        // WebSockets
        app.ws("/api/ws", ws -> {
            ws.onConnect(ctx -> connectedClients.add(ctx));
            ws.onClose(ctx -> connectedClients.remove(ctx));
            ws.onError(ctx -> connectedClients.remove(ctx));
        });

        // Submit a new order
        app.post("/api/orders", ctx -> {
            OrderPayload payload = ctx.bodyAsClass(OrderPayload.class);
            
            // Basic validation
            if (payload.tradingPair == null || payload.userId == null || payload.orderId == null 
                    || payload.type == null || payload.side == null) {
                ctx.status(HttpStatus.BAD_REQUEST).result("Missing required order fields");
                return;
            }
            if (payload.type == OrderType.LIMIT && payload.price <= 0) {
                ctx.status(HttpStatus.BAD_REQUEST).result("LIMIT orders require a price > 0");
                return;
            }
            if (payload.type != OrderType.CANCEL && payload.quantity <= 0) {
                ctx.status(HttpStatus.BAD_REQUEST).result("Quantity must be > 0");
                return;
            }

            // Map to domain command
            OrderCommand cmd = new OrderCommand();
            cmd.tradingPair = payload.tradingPair;
            cmd.userId = payload.userId;
            cmd.orderId = payload.orderId;
            cmd.type = payload.type;
            cmd.side = payload.side;
            cmd.price = payload.price;
            cmd.quantity = payload.quantity;

            long seq = sequencerService.submitOrder(cmd);
            ctx.status(HttpStatus.ACCEPTED).json(new SubmitResponse(seq, "Order accepted"));
        });

        // Cancel an order
        app.delete("/api/orders/{orderId}", ctx -> {
            String orderId = ctx.pathParam("orderId");
            String userId = ctx.queryParam("userId");
            String tradingPair = ctx.queryParam("tradingPair");

            if (userId == null || tradingPair == null) {
                ctx.status(HttpStatus.BAD_REQUEST).result("Missing userId or tradingPair query parameter");
                return;
            }

            OrderCommand cmd = new OrderCommand();
            cmd.orderId = orderId;
            cmd.userId = userId;
            cmd.tradingPair = tradingPair;
            cmd.type = OrderType.CANCEL;

            long seq = sequencerService.submitOrder(cmd);
            ctx.status(HttpStatus.ACCEPTED).json(new SubmitResponse(seq, "Cancel request accepted"));
        });
    }

    public void stop() {
        if (app != null) {
            app.stop();
        }
    }

    public static void broadcastMarketData(String json) {
        connectedClients.forEach(ctx -> {
            if (ctx.session != null && ctx.session.isOpen()) {
                ctx.send(json);
            }
        });
    }

    // DTO for incoming order payload
    public static class OrderPayload {
        public String tradingPair;
        public String userId;
        public String orderId;
        public OrderType type;
        public exchangecore.domain.OrderSide side;
        public long price;
        public long quantity;
    }

    // DTO for submit response
    public static class SubmitResponse {
        public long sequence;
        public String message;

        public SubmitResponse(long sequence, String message) {
            this.sequence = sequence;
            this.message = message;
        }
    }
}
