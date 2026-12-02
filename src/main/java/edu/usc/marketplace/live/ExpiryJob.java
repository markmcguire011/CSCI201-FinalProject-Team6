package edu.usc.marketplace.live;

import edu.usc.marketplace.dao.ListingActions;

import java.util.function.Supplier;
import java.util.logging.Level;
import java.util.logging.Logger;

/**
 * The daily job (section 14, Daily expiry): marks listings with no activity for 60 days as Expired.
 * AppLifecycleListener runs it once when the server starts and then every 24 hours.
 *
 * It catches every exception, because an exception thrown out of a scheduled task stops it from ever running again.
 */
public class ExpiryJob implements Runnable {
    private static final Logger LOG = Logger.getLogger(ExpiryJob.class.getName());

    private final Supplier<ListingActions> listings;

    public ExpiryJob() {
        this(ListingActions::new);
    }

    /** Used by tests. */
    public ExpiryJob(Supplier<ListingActions> listings) {
        this.listings = listings;
    }

    @Override
    public void run() {
        try {
            listings.get().expireInactiveListings();
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "The daily listing expiry failed; it will try again tomorrow.", e);
        }
    }
}
