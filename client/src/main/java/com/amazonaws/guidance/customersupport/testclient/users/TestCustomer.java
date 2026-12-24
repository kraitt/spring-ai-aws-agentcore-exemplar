package com.amazonaws.guidance.customersupport.testclient.users;

import java.util.List;

/**
 * One of the customers the deployed system is seeded with by {@code --setup-test-users}.
 *
 * <p>
 * Deliberately free of any SDK type: what a user pool wants these fields called is
 * {@link CognitoCustomerAdministrator}'s business, and keeping it there is what lets the roster
 * be read and asserted on without credentials.
 *
 * @param email the username the customer signs in with
 * @param customerId the value of the {@code custom:customer_id} attribute, which is how every
 * agent resolves who is calling -- and the reason this roster exists rather than the attributeless
 * user {@code --verify-authentication --create-test-user} can make
 * @param givenName the customer's first name, optional
 * @param familyName the customer's surname, optional
 */
public record TestCustomer(String email, String customerId, String givenName, String familyName) {

    /**
     * The customers to create, matching the demographics the seeded customer database holds
     * against each id. The names come from the AWS Style Guide's example set.
     */
    private static final List<TestCustomer> ROSTER = List.of(
            // cust001: 28, male, $70-90k, San Francisco, gold
            new TestCustomer("mateo_jackson@example.com", "cust001", "Mateo", "Jackson"),
            // cust002: 32, female, $50-70k, New York, silver
            new TestCustomer("martha_rivera@example.com", "cust002", "Martha", "Rivera"),
            // cust003: 24, male, $30-50k, Austin, bronze
            new TestCustomer("carlos_salazar@example.com", "cust003", "Carlos", "Salazar"),
            // cust004: 45, male, $100k+, Seattle, platinum
            new TestCustomer("richard_roe@example.com", "cust004", "Richard", "Roe"),
            // cust005: 20, female, $20-30k, Boston, bronze
            new TestCustomer("jane_doe@example.com", "cust005", "Jane", "Doe"),
            // cust006: 38, female, $70-90k, Chicago, gold
            new TestCustomer("mary_major@example.com", "cust006", "Mary", "Major"),
            // cust007: 26, male, $50-70k, Los Angeles, silver
            new TestCustomer("diego_ramirez@example.com", "cust007", "Diego", "Ramirez"),
            // cust008: 35, female, $90-100k, Denver, gold
            new TestCustomer("saanvi_sarkar@example.com", "cust008", "Saanvi", "Sarkar"),
            // cust009: 29, male, $40-60k, Miami, silver
            new TestCustomer("jorge_souza@example.com", "cust009", "Jorge", "Souza"),
            // cust010: 41, female, $80-100k, Portland, platinum
            new TestCustomer("shirley_rodriguez@example.com", "cust010", "Shirley", "Rodriguez"));

    /** @return every customer to create, in the order they are created and written */
    public static List<TestCustomer> roster() {
        return ROSTER;
    }
}
