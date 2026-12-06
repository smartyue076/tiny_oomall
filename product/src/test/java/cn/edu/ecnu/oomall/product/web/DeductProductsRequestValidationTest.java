package cn.edu.ecnu.oomall.product.web;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;

class DeductProductsRequestValidationTest {
    private static final ValidatorFactory validatorFactory = Validation.buildDefaultValidatorFactory();
    private static final Validator validator = validatorFactory.getValidator();

    @AfterAll
    static void closeValidatorFactory() {
        validatorFactory.close();
    }

    @Test
    void invalidRequestRejectsBlankIdsAndInvalidItemValues() {
        DeductItemRequest item = new DeductItemRequest(0L, 0);
        DeductProductsRequest request = new DeductProductsRequest("", "", List.of(item));

        Set<ConstraintViolation<DeductProductsRequest>> violations = validator.validate(request);
        Set<String> fields = violations.stream()
                .map(violation -> violation.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());

        assertThat(fields).contains("operationId", "orderSn", "items[0].productId", "items[0].quantity");
    }

    @Test
    void requestRejectsAnEmptyItemList() {
        DeductProductsRequest request = new DeductProductsRequest(
                "deduct-order-20260924-0001", "202609240001", List.of());

        Set<ConstraintViolation<DeductProductsRequest>> violations = validator.validate(request);
        Set<String> fields = violations.stream()
                .map(violation -> violation.getPropertyPath().toString())
                .collect(java.util.stream.Collectors.toSet());

        assertThat(fields).contains("items");
    }

    @Test
    void validRequestHasNoValidationViolations() {
        DeductItemRequest item = new DeductItemRequest(7L, 2);
        DeductProductsRequest request = new DeductProductsRequest(
                "deduct-order-20260924-0001", "202609240001", List.of(item));

        Set<ConstraintViolation<DeductProductsRequest>> violations = validator.validate(request);

        assertThat(violations).isEmpty();
    }
}
