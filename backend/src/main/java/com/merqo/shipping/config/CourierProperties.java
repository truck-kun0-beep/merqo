package com.merqo.shipping.config;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

/**
 * Binds the courier environment variables of the deployment.
 *
 * <p>Responsibility: read {@code COURIER_MODE} and the credentials of the two couriers from the
 * environment and present them as a typed value object. The secrets never leave this class: the
 * rest of the code only ever asks whether a courier is configured.
 *
 * <p>The credentials are never stored in the database, never written into an audit row, never put
 * into a log line and never sent to the browser. {@link #toString()} therefore prints only the
 * names of the variables and never their values.
 *
 * <p>OOP concepts demonstrated:
 *
 * <ul>
 *   <li><b>Encapsulation</b> - the raw strings never reach the rest of the code.
 *   <li><b>Composition</b> - the two couriers are grouped into one object instead of being passed
 *       around separately.
 * </ul>
 */
@Component
@ConfigurationProperties(prefix = "merqo.courier")
public class CourierProperties {

    /** The mode that runs the simulated courier. */
    public static final String MODE_MOCK = "mock";

    /** The mode that runs the real Pathao adapter. */
    public static final String MODE_PATHAO = "pathao";

    /** The mode that runs the real Steadfast adapter. */
    public static final String MODE_STEADFAST = "steadfast";

    private String mode = MODE_MOCK;

    private Pathao pathao = new Pathao();

    private Steadfast steadfast = new Steadfast();

    /**
     * The active courier mode.
     *
     * @return {@code mock}, {@code pathao} or {@code steadfast}
     */
    public String getMode() {
        return mode;
    }

    /**
     * Sets the courier mode.
     *
     * @param mode the new mode
     */
    public void setMode(String mode) {
        this.mode = mode;
    }

    /**
     * The Pathao settings.
     *
     * @return the Pathao settings
     */
    public Pathao getPathao() {
        return pathao;
    }

    /**
     * Sets the Pathao settings.
     *
     * @param pathao the new settings
     */
    public void setPathao(Pathao pathao) {
        this.pathao = pathao;
    }

    /**
     * The Steadfast settings.
     *
     * @return the Steadfast settings
     */
    public Steadfast getSteadfast() {
        return steadfast;
    }

    /**
     * Sets the Steadfast settings.
     *
     * @param steadfast the new settings
     */
    public void setSteadfast(Steadfast steadfast) {
        this.steadfast = steadfast;
    }

    @Override
    public String toString() {
        return "CourierProperties[pathao=***, steadfast=***]";
    }

    /**
     * The Pathao credentials and the base URL of its API.
     *
     * <p>PROVISIONAL: the field names follow the official Pathao Merchant API documentation (see
     * {@code docs/COURIERS.md}). Slice K verifies them against the live documentation and corrects
     * them if the official names differ.
     */
    public static class Pathao {

        private String baseUrl = "";
        private String clientId = "";
        private String clientSecret = "";
        private String username = "";
        private String password = "";
        private String storeId = "";

        /**
         * The base URL of the Pathao API.
         *
         * @return the base URL
         */
        public String getBaseUrl() {
            return baseUrl;
        }

        /**
         * Sets the base URL.
         *
         * @param baseUrl the new base URL
         */
        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        /**
         * The client id.
         *
         * @return the client id
         */
        public String getClientId() {
            return clientId;
        }

        /**
         * Sets the client id.
         *
         * @param clientId the new client id
         */
        public void setClientId(String clientId) {
            this.clientId = clientId;
        }

        /**
         * The client secret.
         *
         * @return the client secret
         */
        public String getClientSecret() {
            return clientSecret;
        }

        /**
         * Sets the client secret.
         *
         * @param clientSecret the new client secret
         */
        public void setClientSecret(String clientSecret) {
            this.clientSecret = clientSecret;
        }

        /**
         * The merchant email.
         *
         * @return the username
         */
        public String getUsername() {
            return username;
        }

        /**
         * Sets the merchant email.
         *
         * @param username the new username
         */
        public void setUsername(String username) {
            this.username = username;
        }

        /**
         * The merchant password.
         *
         * @return the password
         */
        public String getPassword() {
            return password;
        }

        /**
         * Sets the merchant password.
         *
         * @param password the new password
         */
        public void setPassword(String password) {
            this.password = password;
        }

        /**
         * The store id of the pickup point.
         *
         * @return the store id
         */
        public String getStoreId() {
            return storeId;
        }

        /**
         * Sets the store id.
         *
         * @param storeId the new store id
         */
        public void setStoreId(String storeId) {
            this.storeId = storeId;
        }

        /**
         * Whether every credential the Pathao API needs is present.
         *
         * @return {@code true} when the courier may be used
         */
        public boolean isConfigured() {
            return present(baseUrl)
                    && present(clientId)
                    && present(clientSecret)
                    && present(username)
                    && present(password)
                    && present(storeId);
        }

        @Override
        public String toString() {
            return "Pathao[baseUrl="
                    + baseUrl
                    + ", clientId=***, clientSecret=***, username=***, password=***, storeId=***]";
        }
    }

    /**
     * The Steadfast credentials and the base URL of its API.
     *
     * <p>PROVISIONAL: the field names follow the official Steadfast Courier API documentation (see
     * {@code docs/COURIERS.md}). Slice K verifies them against the live documentation and corrects
     * them if the official names differ.
     */
    public static class Steadfast {

        private String baseUrl = "";
        private String apiKey = "";
        private String secretKey = "";

        /**
         * The base URL of the Steadfast API.
         *
         * @return the base URL
         */
        public String getBaseUrl() {
            return baseUrl;
        }

        /**
         * Sets the base URL.
         *
         * @param baseUrl the new base URL
         */
        public void setBaseUrl(String baseUrl) {
            this.baseUrl = baseUrl;
        }

        /**
         * The API key.
         *
         * @return the API key
         */
        public String getApiKey() {
            return apiKey;
        }

        /**
         * Sets the API key.
         *
         * @param apiKey the new API key
         */
        public void setApiKey(String apiKey) {
            this.apiKey = apiKey;
        }

        /**
         * The secret key.
         *
         * @return the secret key
         */
        public String getSecretKey() {
            return secretKey;
        }

        /**
         * Sets the secret key.
         *
         * @param secretKey the new secret key
         */
        public void setSecretKey(String secretKey) {
            this.secretKey = secretKey;
        }

        /**
         * Whether every credential the Steadfast API needs is present.
         *
         * @return {@code true} when the courier may be used
         */
        public boolean isConfigured() {
            return present(baseUrl) && present(apiKey) && present(secretKey);
        }

        @Override
        public String toString() {
            return "Steadfast[baseUrl=" + baseUrl + ", apiKey=***, secretKey=***]";
        }
    }

    private static boolean present(String value) {
        return value != null && !value.isBlank();
    }
}
