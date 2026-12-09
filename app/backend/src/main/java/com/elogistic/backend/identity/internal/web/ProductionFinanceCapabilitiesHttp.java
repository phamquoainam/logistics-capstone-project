package com.elogistic.backend.identity.internal.web;

import com.elogistic.backend.identity.api.StaffAdministration;
import com.elogistic.backend.identity.internal.application.port.FinanceChargeCapabilities;
import com.elogistic.backend.identity.api.finance.FinanceChargesAdmission;
import jakarta.servlet.http.*;
import java.io.IOException;
import java.time.Instant;
import java.util.*;
import java.util.function.BooleanSupplier;
import tools.jackson.core.StreamReadFeature;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import static com.elogistic.backend.identity.api.StaffAdministration.Code.*;

/** Purpose-specific routes inside the existing SYSTEM CSRF/Origin admission surface. */
public final class ProductionFinanceCapabilitiesHttp {
    private static final String BASE = "/api/v1/admin/workforce/";
    private static final String ITEM = BASE + "[a-f0-9-]{36}/finance-capabilities";
    private static final String COMMANDS = BASE + "[a-f0-9-]{36}/finance-capability-commands/[a-f0-9-]{36}";
    private static final JsonMapper JSON = JsonMapper.builder().enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
        .enable(tools.jackson.databind.DeserializationFeature.FAIL_ON_TRAILING_TOKENS).build();
    private final StaffAdministration authority;
    private final FinanceChargeCapabilities capabilities;
    private final BooleanSupplier enabled;

    public ProductionFinanceCapabilitiesHttp(StaffAdministration authority, FinanceChargeCapabilities capabilities, BooleanSupplier enabled) {
        this.authority = Objects.requireNonNull(authority); this.capabilities = Objects.requireNonNull(capabilities);
        this.enabled = Objects.requireNonNull(enabled);
    }
    private static String path(HttpServletRequest request) { return request.getRequestURI().substring(request.getContextPath().length()); }
    public boolean matches(HttpServletRequest request) { String path=path(request);return path.matches(ITEM + "(?:/.*)?") || path.matches(COMMANDS); }
    public boolean mutation(HttpServletRequest request) { return matches(request) && "POST".equals(request.getMethod()); }
    private record Result(int status, Object body, long version) {}

    public void handle(HttpServletRequest request, HttpServletResponse response, UUID requestId) throws IOException {
        try {
            if (!enabled.getAsBoolean()) throw new StaffAdministration.Failure(SERVICE_UNAVAILABLE);
            String path = path(request);
            UUID target = id(path.substring(BASE.length(), BASE.length() + 36));
            boolean recovery = path.matches(COMMANDS);
            String suffix = recovery ? null : path.substring(BASE.length() + 36 + "/finance-capabilities".length());
            Result result = authority.execute(requestId, target, context -> {
                if (request.getQueryString() != null) throw invalid();
                if ("GET".equals(request.getMethod())) {
                    if (request.getContentLengthLong() > 0 || request.getHeader("Transfer-Encoding") != null) throw invalid();
                    if (recovery) {
                        var body = capabilities.receipt(context, target, id(path.substring(path.lastIndexOf('/') + 1)));
                        return new Result(200, body, body.committedVersion());
                    }
                    if (suffix.isEmpty()) {
                        var body = capabilities.list(context, target);
                        return new Result(200, body, body.targetVersion());
                    }
                }
                if (!recovery && "POST".equals(request.getMethod()) && (suffix.isEmpty() || suffix.matches("/[a-f0-9-]{36}/revoke"))) {
                    UUID key = id(singleHeader(request, "Idempotency-Key"));
                    if (request.getHeader("If-Match") == null) throw new StaffAdministration.Failure(PRECONDITION_REQUIRED);
                    String rawVersion = singleHeader(request, "If-Match");
                    if (rawVersion == null || !rawVersion.matches("\"v[1-9][0-9]{0,17}\"")) throw invalid();
                    long expected = Long.parseLong(rawVersion.substring(2, rawVersion.length() - 1));
                    byte[] bytes = body(request);
                    try {
                        JsonNode body = JSON.readTree(bytes);
                        boolean grant = suffix.isEmpty();
                        Set<String> fields = grant ? Set.of("scopeKind", "scopeId", "organizationId", "permission", "effectiveFrom", "effectiveTo", "reason")
                            : Set.of("expectedVersion", "reason");
                        if (body == null || !body.isObject() || !body.propertyNames().equals(fields)) throw invalid();
                        String reason = text(body, "reason", 500);
                        FinanceChargeCapabilities.Receipt receipt;
                        if (grant) {
                            String kind = text(body, "scopeKind", 32);
                            if (!Set.of("ORGANIZATION", "FACILITY", "PERSONAL_OBLIGATION", "BUSINESS_OBLIGATION").contains(kind)
                                    || !"FINANCE_CHARGES_READ".equals(text(body, "permission", 32))) throw invalid();
                            UUID organization = body.get("organizationId").isNull() ? null : id(text(body, "organizationId", 36));
                            var command = new FinanceChargeCapabilities.Grant(target, expected, FinanceChargesAdmission.Kind.valueOf(kind),
                                id(text(body, "scopeId", 36)), organization, FinanceChargesAdmission.Permission.FINANCE_CHARGES_READ,
                                Instant.parse(text(body, "effectiveFrom", 40)), Instant.parse(text(body, "effectiveTo", 40)), reason);
                            receipt = capabilities.grant(context, key, command);
                        } else {
                            JsonNode version = body.get("expectedVersion");
                            if (!version.isIntegralNumber() || !version.canConvertToLong() || version.asLong() < 1) throw invalid();
                            receipt = capabilities.revoke(context, key, new FinanceChargeCapabilities.Revoke(target, expected, id(suffix.substring(1, 37)), version.asLong(), reason));
                        }
                        return new Result(grant ? 201 : 200, receipt, receipt.committedVersion());
                    } catch (StaffAdministration.Failure failure) { throw failure; }
                    catch (RuntimeException malformed) { throw invalid(); }
                    finally { Arrays.fill(bytes, (byte) 0); }
                }
                throw new StaffAdministration.Failure(RESOURCE_NOT_FOUND);
            });
            response.setStatus(result.status()); response.setHeader("Cache-Control", "no-store");
            response.setHeader("ETag", "\"v" + result.version() + "\"");
            response.setContentType("application/json"); response.getWriter().write(JSON.writeValueAsString(result.body()));
        } catch (StaffAdministration.Failure failure) {
            int status = switch (failure.code()) {
                case SESSION_INVALID -> 401; case AUTHORITY_REQUIRED -> 403; case RESOURCE_NOT_FOUND -> 404;
                case PRECONDITION_REQUIRED -> 428; case PRECONDITION_STALE -> 412; case IDEMPOTENCY_CONFLICT,INVALID_ACCOUNT_STATE,IDENTITY_CONFLICT -> 409;
                case VALIDATION_FAILED -> 400; default -> 503;
            };
            response.setStatus(status); response.setHeader("Cache-Control", "no-store"); response.setContentType("application/json");
            response.getWriter().write(JSON.writeValueAsString(Map.of("code", failure.code().name())));
        }
    }
    private static String singleHeader(HttpServletRequest request, String name) {
        var values = request.getHeaders(name); if (values == null || !values.hasMoreElements()) throw invalid();
        String value = values.nextElement(); if (values.hasMoreElements()) throw invalid(); return value;
    }
    private static UUID id(String value) {
        if (value == null || !value.matches("[a-f0-9]{8}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{4}-[a-f0-9]{12}")) throw invalid();
        UUID id = UUID.fromString(value); if (id.equals(new UUID(0, 0))) throw invalid(); return id;
    }
    private static String text(JsonNode node, String field, int max) {
        JsonNode value = node.get(field); if (value == null || !value.isString()) throw invalid();
        String text = value.asString();
        if (text.isBlank() || !text.equals(text.strip()) || text.length() > max || text.codePoints().anyMatch(Character::isISOControl)) throw invalid();
        return text;
    }
    private static byte[] body(HttpServletRequest request) {
        if (!"application/json".equalsIgnoreCase(Objects.toString(request.getContentType(), "").split(";", 2)[0]) || request.getContentLengthLong() > 16_384) throw invalid();
        try {
            byte[] bytes = request.getInputStream().readNBytes(16_385);
            if (bytes.length > 16_384) { Arrays.fill(bytes, (byte) 0); throw invalid(); }
            return bytes;
        } catch (IOException failure) { throw invalid(); }
    }
    private static StaffAdministration.Failure invalid() { return new StaffAdministration.Failure(VALIDATION_FAILED); }
}
