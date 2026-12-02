# USC Marketplace

USC Marketplace is a web application for USC students and alumni to buy and sell goods and services. Guests can search campus listings and view seller profiles. Members with a verified USC email address can post listings, contact sellers, and review completed purchases. Buyers and sellers arrange payment and pickup directly.

Developed by Team 6 for USC CSCI 201, Principles of Software Development.

## Local setup

**Prerequisites:** JDK 17, Apache Tomcat 10.1, MySQL 8, and Eclipse with Java web development tools.

1. Clone the repository and enter the project directory.

   ```sh
   git clone https://github.com/markmcguire011/CSCI201-FinalProject-Team6.git
   cd CSCI201-FinalProject-Team6
   ```

2. Create the MySQL database and initialize its tables. Run the following in a MySQL client opened from the project directory, using a database administrator account.

   ```sql
   CREATE DATABASE usc_marketplace CHARACTER SET utf8mb4;
   SOURCE database/schema.sql;
   ```

   Create a separate application account with SELECT, INSERT, UPDATE, and DELETE privileges on `usc_marketplace.*`.

3. Copy [config.properties.example](WebContent/WEB-INF/config.properties.example) to `WebContent/WEB-INF/config.properties`. Set `db.url`, `db.user`, and `db.password` to match the local database and application account. Keep the file containing credentials out of version control.

4. Import the existing project into Eclipse. Select Java 17 as the compiler level and Tomcat 10.1 as the targeted runtime. In the **Servers** view, add **USCMarketplace** to Tomcat and start the server.

5. Open <http://localhost:8080/USCMarketplace/>. A new database starts with an empty feed. Register an account, verify the email address, and create a listing to populate it.

| Optional setting | Behavior |
| --- | --- |
| SMTP settings | With `mail.host` unset, registration codes appear in the Tomcat console. To deliver email, configure the mail properties in the example file. |
| `upload.dir` | Sets the storage directory for photos and private payment proofs. The default is `usc-marketplace-uploads` under the Tomcat user's home directory. The server needs write access. |

## Features and permissions

| Role | Available actions |
| --- | --- |
| Guest | Browse and filter listings, open item details, and view public profiles. |
| Registered user | Verify a USC email address and report a listing or user. |
| Verified member | Create and edit owned listings, save items, message sellers, and review a purchase as its recorded buyer. |
| Administrator | Resolve reports, hide listings, suspend accounts, and inspect private payment proofs. |

Each conversation belongs to a specific listing. A seller can mark a listing **Pending** while arranging pickup. To record a sale, the seller selects a buyer from that listing’s conversations and attaches proof of payment. The selected buyer can then submit one review, with a rating of one to five stars and an optional comment. A buyer can choose to display the review anonymously.

## Architecture

The [browser client](WebContent/) uses HTML, CSS, and JavaScript. It calls [Java servlets](src/main/java/edu/usc/marketplace/servlet/) over HTTP. Services enforce rules such as listing ownership and buyer eligibility. Data access objects read and write MySQL records through JDBC. The [database schema](database/schema.sql) defines the relationships among users, listings, conversations, sales, and reviews. Uploaded files live on disk, so a backup requires both MySQL and the upload directory.

A price change illustrates how the application handles concurrent edits and live updates:

1. The seller submits the price and the listing version shown when the edit form opened. If another request has already changed the listing, the server rejects the stale edit and asks the seller to refresh.
2. The server commits the new price and a listing event in the same database transaction. A rollback discards both.
3. A [background worker](src/main/java/edu/usc/marketplace/app/ListingJobs.java) reads committed events. The [listing WebSocket](src/main/java/edu/usc/marketplace/servlet/ListingEvents.java) notifies connected browsers, which fetch the latest listing through the API. This updates the public feed independently of private chat.

## Testing

Run the [JUnit tests](test/) in Eclipse with the project root as the working directory. Add the test directory as a source folder and include JUnit Jupiter and the required test dependencies on the test classpath. The suites cover registration, authorization, listing changes, messaging, and buyer reviews. See [ReviewsDatabaseTest.java](test/section13/ReviewsDatabaseTest.java) for a database-backed example.

The MySQL integration tests create and drop temporary schemas. Use a dedicated account on a local test server and set these environment variables in the JUnit launch configuration:

- `MARKETPLACE_TEST_MYSQL_PORT`
- `MARKETPLACE_TEST_MYSQL_USER`
- `MARKETPLACE_TEST_MYSQL_PASSWORD`

For a manual check, open separate buyer and seller sessions. Publish a listing, find it as the buyer, and start a conversation. Change the price as the seller and check the buyer’s open feed. Record the sale with a sample proof, submit a review as the buyer, and confirm that a second review for the same sale is rejected.

## Troubleshooting

| Symptom | What to check |
| --- | --- |
| Tomcat reports a database connection error | Confirm MySQL is running and the JDBC URL, credentials, and database privileges match the local instance. |
| The home page returns 404 | Check that Eclipse deployed the project and that the URL uses its configured context name. |
| A verification email does not arrive | Check whether SMTP is configured. In local console mode, read the code in the Tomcat log. |
| An upload fails | Confirm the Tomcat user can write to the configured upload directory. |
