package com.amazonaws.guidance.customersupport.supervisor.auth;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;

import static org.assertj.core.api.Assertions.assertThat;

class CognitoUserTest {

    @Nested
    @DisplayName("fullName")
    class FullName {

        @Test
        void joinsGivenAndFamilyNameWithASpace() {
            var user = new CognitoUser("sub-1", "CUST-1", "Ada", "Lovelace", "ada@example.com");

            assertThat(user.fullName()).isEqualTo("Ada Lovelace");
        }

        @Test
        void fallsBackToTheGivenNameWhenTheFamilyNameIsUnset() {
            var user = new CognitoUser("sub-1", "CUST-1", "Ada", null, "ada@example.com");

            assertThat(user.fullName()).isEqualTo("Ada");
        }

        @Test
        void fallsBackToTheFamilyNameWhenTheGivenNameIsUnset() {
            var user = new CognitoUser("sub-1", "CUST-1", null, "Lovelace", "ada@example.com");

            assertThat(user.fullName()).isEqualTo("Lovelace");
        }

        @Test
        void isNullWhenNeitherNameIsSet() {
            var user = new CognitoUser("sub-1", "CUST-1", null, null, "ada@example.com");

            assertThat(user.fullName()).isNull();
        }

    }

    @Nested
    @DisplayName("toString")
    class ToString {

        @Test
        void omitsTheAttributesThatIdentifyTheUserPersonally() {
            var user = new CognitoUser("sub-1", "CUST-1", "Ada", "Lovelace", "ada@example.com");

            assertThat(user.toString()).doesNotContain("Ada", "Lovelace", "ada@example.com");
        }

        @Test
        void keepsTheUsernameAndCustomerIdSoLogLinesStayTraceable() {
            var user = new CognitoUser("sub-1", "CUST-1", "Ada", "Lovelace", "ada@example.com");

            assertThat(user.toString()).isEqualTo("CognitoUser[username=sub-1, customerId=CUST-1]");
        }

    }

}
