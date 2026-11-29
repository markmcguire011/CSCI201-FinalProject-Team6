package section7;

import edu.usc.marketplace.model.Listing;
import edu.usc.marketplace.service.NotificationService;

import java.sql.Connection;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/** Records what the listing service reports instead of writing notifications. */
class FakeNotifications extends NotificationService {
    FakeTransactions transactions;
    Listing before, after;
    boolean changedInTransaction;
    List<Integer> savers = List.of();          // who onListingChanged says it notified
    final List<Integer> pushed = new ArrayList<>();

    FakeNotifications() {
        super(null);
    }

    @Override
    public List<Integer> onListingChanged(Connection c, Listing before, Listing after) {
        this.before = before;
        this.after = after;
        changedInTransaction = transactions != null && transactions.running;
        return savers;
    }

    @Override
    public void push(Collection<Integer> users) {
        pushed.addAll(users);
    }
}
