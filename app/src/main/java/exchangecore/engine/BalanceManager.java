package exchangecore.engine;

import java.util.HashMap;
import java.util.Map;

/**
 * Manages the available and escrowed balances of users.
 * Kept on the single Exchange Core thread, solving race conditions inherently.
 */
public final class BalanceManager {

    private static final class UserBalance {
        long available;
        long reserved;
    }

    // Map: userId -> (Asset -> Balance)
    // For V1, simplified to String allocations for user and asset keys
    private final Map<String, Map<String, UserBalance>> balances = new HashMap<>();

    public void initBalance(String userId, String asset, long amount) {
        getOrCreateBalance(userId, asset).available = amount;
    }

    public boolean reserve(String userId, String asset, long amount) {
        UserBalance bal = getOrCreateBalance(userId, asset);
        if (bal.available >= amount) {
            bal.available -= amount;
            bal.reserved += amount;
            return true;
        }
        return false;
    }

    public void release(String userId, String asset, long amount) {
        UserBalance bal = getOrCreateBalance(userId, asset);
        if (bal.reserved >= amount) {
            bal.reserved -= amount;
            bal.available += amount;
        } else {
            throw new IllegalStateException("System Error: Released more than reserved!");
        }
    }

    public void settleTrade(String buyerId, String sellerId, String baseAsset, String quoteAsset, long price, long quantity) {
        long quoteValue = (price * quantity) / 1_00000000L; // Scaled value

        // Buyer logic: Reserve Quote (funds), receives Base (asset)
        release(buyerId, quoteAsset, quoteValue); // Destroy escrow
        getOrCreateBalance(buyerId, baseAsset).available += quantity;

        // Seller logic: Reserve Base (asset), receives Quote (funds)
        release(sellerId, baseAsset, quantity); // Destroy escrow
        getOrCreateBalance(sellerId, quoteAsset).available += quoteValue;
    }

    private UserBalance getOrCreateBalance(String userId, String asset) {
        return balances
                .computeIfAbsent(userId, k -> new HashMap<>())
                .computeIfAbsent(asset, k -> new UserBalance());
    }
}
