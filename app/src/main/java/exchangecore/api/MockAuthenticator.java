package exchangecore.api;

import io.javalin.http.Context;
import io.javalin.http.UnauthorizedResponse;

/**
 * A simple mock authenticator for the API Gateway.
 */
public class MockAuthenticator {
    private static final String VALID_API_KEY = "super-secret-key";

    public static void authenticate(Context ctx) throws Exception {
        String apiKey = ctx.header("X-API-Key");
        if (apiKey == null || !apiKey.equals(VALID_API_KEY)) {
            throw new UnauthorizedResponse("Invalid or missing X-API-Key");
        }
    }
}
