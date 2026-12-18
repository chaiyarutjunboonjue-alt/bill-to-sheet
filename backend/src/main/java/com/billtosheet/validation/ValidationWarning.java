package com.billtosheet.validation;

import com.fasterxml.jackson.annotation.JsonInclude;
import java.util.Map;

@JsonInclude(JsonInclude.Include.NON_NULL)
public record ValidationWarning(String code, String severity, String message, Map<String, Object> details) {}
