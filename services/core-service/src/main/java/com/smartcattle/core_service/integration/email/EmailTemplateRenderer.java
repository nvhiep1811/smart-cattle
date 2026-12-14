package com.smartcattle.core_service.integration.email;

import org.thymeleaf.TemplateEngine;
import org.thymeleaf.context.Context;
import org.thymeleaf.templatemode.TemplateMode;
import org.thymeleaf.templateresolver.ClassLoaderTemplateResolver;

import java.net.URI;
import java.text.NumberFormat;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.List;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.ResourceBundle;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

public class EmailTemplateRenderer {
    private static final Pattern PLACEHOLDER = Pattern.compile("%\\{([^}]+)}");
    private static final String EMAIL_PATTERN = "^[^\\s@,;]+@[^\\s@,;]+\\.[^\\s@,;]+$";
    private static final ZoneId DEFAULT_DISPLAY_ZONE = ZoneId.of("Asia/Ho_Chi_Minh");
    private static final Set<String> DATE_FIELDS = Set.of("appliedAt", "effectiveAt", "expiryAt", "downgradeAt");
    private static final List<String> DETAILS = List.of("farmName", "planName", "amount", "currency",
            "reference", "appliedAt", "effectiveAt", "status", "expiryAt", "days", "renewalPrice", "downgradeAt",
            "event", "ticketId", "sessionId");
    private final Locale defaultLocale;
    private final ZoneId displayZone;
    private final TemplateEngine engine;

    public EmailTemplateRenderer(Locale defaultLocale) {
        this(defaultLocale, DEFAULT_DISPLAY_ZONE);
    }

    public EmailTemplateRenderer(Locale defaultLocale, ZoneId displayZone) {
        this.defaultLocale = defaultLocale != null && "en".equals(defaultLocale.getLanguage())
                ? Locale.ENGLISH : Locale.forLanguageTag("vi");
        this.displayZone = displayZone == null ? DEFAULT_DISPLAY_ZONE : displayZone;
        ClassLoaderTemplateResolver resolver = new ClassLoaderTemplateResolver();
        resolver.setPrefix("email/");
        resolver.setSuffix(".html");
        resolver.setCharacterEncoding("UTF-8");
        resolver.setTemplateMode(TemplateMode.HTML);
        resolver.setCacheable(true);
        engine = new TemplateEngine();
        engine.setTemplateResolver(resolver);
    }

    public EmailMessage render(EmailTemplateRequest request) {
        if (request == null || request.template() == null || request.recipient() == null
                || !request.recipient().matches(EMAIL_PATTERN)) {
            throw new IllegalArgumentException("Invalid email request");
        }
        TemplateSpec spec = specification(request.template());
        validateVariables(request.variables(), spec.plainRequired(), spec.plainOptional());
        validateVariables(request.secretVariables(), spec.secretRequired(), spec.secretOptional());
        if (request.variables().containsKey("nextAccessState")
                && !Set.of("FREE", "READ_ONLY").contains(request.variables().get("nextAccessState"))) {
            throw new IllegalArgumentException("Invalid next subscription access state");
        }
        Locale requested = request.locale() == null ? defaultLocale : request.locale();
        Locale locale = "en".equals(requested.getLanguage()) ? Locale.ENGLISH
                : "vi".equals(requested.getLanguage()) ? Locale.forLanguageTag("vi") : defaultLocale;
        ResourceBundle copy = ResourceBundle.getBundle("email.messages", locale,
                ResourceBundle.Control.getNoFallbackControl(ResourceBundle.Control.FORMAT_PROPERTIES));
        String key = request.template().name();
        String presentationKey = presentationKey(request, copy);
        Map<String, String> variables = displayVariables(request, copy, locale);
        String heading = copy.getString(presentationKey + ".subject");
        String subject = "SmartCattle - " + heading;
        String body = interpolate(copy.getString(presentationKey + ".body"), variables, request, spec);
        for (String optional : List.of("effectiveAt", "renewalPrice", "downgradeAt", "actionUrl")) {
            String value = variables.getOrDefault(optional, request.secretVariables().get(optional));
            String suffix = key + ".body." + optional;
            if (value != null && !value.isBlank() && copy.containsKey(suffix))
                body += interpolate(copy.getString(suffix), variables, request, spec);
        }
        // Outbox delivery deadlines are not user-facing link/token expiry dates.
        String expiry = request.expiresAt() == null || spec.secretRequired().isEmpty()
                ? "" : formatInstant(request.expiresAt(), locale);
        if (!expiry.isBlank()) body += "\n" + copy.getString("expiry") + ": " + expiry;

        // Only known server-selected links can become hrefs. Values are never templates.
        String actionUrl = "";
        for (String name : List.of("actionUrl", "ticketUrl", "supportUrl")) {
            String value = request.secretVariables().getOrDefault(name, request.variables().get(name));
            if (value == null || value.isBlank()) {
                if (spec.plainRequired().contains(name) || spec.secretRequired().contains(name))
                    throw new IllegalArgumentException("Missing email link");
                continue;
            }
            validateLink(value, "supportUrl".equals(name));
            if (actionUrl.isEmpty()) actionUrl = value;
        }
        boolean mailLink = !actionUrl.isEmpty() && "mailto".equalsIgnoreCase(URI.create(actionUrl).getScheme());
        String actionDisplayText = mailLink ? URI.create(actionUrl).getRawSchemeSpecificPart() : actionUrl;
        List<Map<String, String>> details = DETAILS.stream()
                .filter(name -> variables.containsKey(name) && !variables.get(name).isBlank())
                .filter(name -> !(name.equals("currency") && request.template() == EmailTemplate.PAYMENT_RECEIPT))
                .map(name -> Map.of("label", copy.getString(detailLabel(name, request)),
                        "value", name.equals("amount") && request.template() == EmailTemplate.PAYMENT_RECEIPT
                                ? variables.get(name) + " " + variables.get("currency") : variables.get(name)))
                .toList();
        Context context = new Context(locale);
        context.setVariable("lang", locale.getLanguage());
        context.setVariable("subject", subject);
        context.setVariable("heading", heading);
        context.setVariable("preheader", copy.getString(copy.containsKey(presentationKey + ".preheader")
                ? presentationKey + ".preheader" : key + ".preheader"));
        context.setVariable("intro", interpolate(copy.getString(presentationKey + ".intro"), variables, request, spec));
        context.setVariable("note", copy.getString(copy.containsKey(presentationKey + ".note")
                ? presentationKey + ".note" : key + ".note"));
        context.setVariable("noteBeforeAction", request.template() == EmailTemplate.PASSWORD_RESET_NOTICE
                || request.template() == EmailTemplate.SECURITY_EVENT_NOTICE);
        context.setVariable("details", details);
        context.setVariable("actionUrl", actionUrl);
        context.setVariable("actionDisplayText", actionDisplayText);
        context.setVariable("actionLabel", copy.getString(key + ".cta"));
        context.setVariable("fallbackLabel", copy.getString(mailLink ? "fallback.mail" : "fallback"));
        context.setVariable("token", request.secretVariables().getOrDefault("token", ""));
        context.setVariable("tokenLabel", copy.getString("token"));
        context.setVariable("expiry", expiry);
        context.setVariable("expiryLabel", copy.getString("expiry"));
        context.setVariable("footer", copy.getString("footer"));
        return new EmailMessage(request.recipient(), subject, body + "\n\n" + copy.getString("footer"),
                engine.process("transactional", context));
    }

    private String interpolate(String text, Map<String, String> variables, EmailTemplateRequest request, TemplateSpec spec) {
        Matcher placeholders = PLACEHOLDER.matcher(text);
        StringBuilder rendered = new StringBuilder();
        while (placeholders.find()) {
            String key = placeholders.group(1);
            String value = variables.get(key);
            if (value == null) value = request.secretVariables().get(key);
            if (value == null && (spec.plainOptional().contains(key) || spec.secretOptional().contains(key))) value = "";
            if (value == null) throw new IllegalArgumentException("Unresolved email variable");
            placeholders.appendReplacement(rendered, Matcher.quoteReplacement(value));
        }
        placeholders.appendTail(rendered);
        return rendered.toString();
    }

    private String presentationKey(EmailTemplateRequest request, ResourceBundle copy) {
        String key = request.template().name();
        String status = request.variables().get("status");
        String candidate = key + "." + status;
        if (request.template() == EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED)
            candidate = key + "." + request.variables().get("changeType") + "." + status;
        if ("READ_ONLY".equals(request.variables().get("nextAccessState"))) {
            if (request.template() == EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED
                    && "CANCELLATION".equals(request.variables().get("changeType")) && "APPLIED".equals(status)) {
                candidate += ".READ_ONLY";
            } else if (request.template() == EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED
                    || request.template() == EmailTemplate.SUBSCRIPTION_EXPIRY_REMINDER) {
                candidate = key + ".READ_ONLY";
            }
        }
        return copy.containsKey(candidate + ".subject") ? candidate : key;
    }

    private String detailLabel(String name, EmailTemplateRequest request) {
        if (request.template() == EmailTemplate.SUBSCRIPTION_CANCELLATION_SCHEDULED) {
            if (name.equals("planName")) return "field.scheduledCancellationPlan";
            if (name.equals("effectiveAt")) return "field.scheduledCancellationAt";
        }
        if (request.template() == EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED
                && "CANCELLATION".equals(request.variables().get("changeType"))
                && "APPLIED".equals(request.variables().get("status"))) {
            if (name.equals("planName")) return "field.cancelledPlan";
            if (name.equals("effectiveAt")) return "field.cancelledAt";
        }
        if (name.equals("status") && request.template() == EmailTemplate.SUPPORT_TICKET_UPDATE
                && "ADMIN_REPLY".equals(request.variables().get("status"))) return "field.update";
        if (name.equals("effectiveAt") && request.template() == EmailTemplate.SUBSCRIPTION_LIFECYCLE_RESOLVED
                && "SUPERSEDED".equals(request.variables().get("status"))) return "field.previousEffectiveAt";
        return "field." + name;
    }

    private Map<String, String> displayVariables(EmailTemplateRequest request, ResourceBundle copy, Locale locale) {
        Map<String, String> variables = new HashMap<>();
        request.variables().forEach((name, value) -> variables.put(name, displayValue(name, value, locale)));
        if (variables.containsKey("status")) {
            String statusKey = "status." + request.template().name() + "." + request.variables().get("status");
            variables.put("status", copy.getString(copy.containsKey(statusKey) ? statusKey : "status.updated"));
        }
        if (request.template() == EmailTemplate.PAYMENT_RECEIPT && "VND".equals(variables.get("currency"))) {
            try {
                long amount = Long.parseLong(variables.get("amount"));
                if (amount >= 0) variables.put("amount", NumberFormat.getIntegerInstance(locale).format(amount));
            } catch (NumberFormatException ignored) {
                // Preserve legacy non-numeric copy; never coerce it into a different amount.
            }
            variables.put("currency", "vi".equals(locale.getLanguage()) ? "₫" : "VND");
        }
        return variables;
    }

    private String displayValue(String key, String value, Locale locale) {
        if (!DATE_FIELDS.contains(key) || value.isBlank()) return value;
        try {
            return formatInstant(Instant.parse(value), locale);
        } catch (DateTimeParseException ignored) {
            try {
                return dateFormatter(locale, false).format(LocalDate.parse(value));
            } catch (DateTimeParseException legacy) {
                // Preserve legacy copy; never invent a timezone for unzoned values.
                return value;
            }
        }
    }

    private String formatInstant(Instant value, Locale locale) {
        var local = value.atZone(displayZone);
        String offset = local.getOffset().getId();
        return dateFormatter(locale, true).format(local) + " (UTC" + (offset.equals("Z") ? "+00:00" : offset) + ")";
    }

    private DateTimeFormatter dateFormatter(Locale locale, boolean withTime) {
        String pattern = "en".equals(locale.getLanguage()) ? "dd MMM uuuu" : "dd/MM/uuuu";
        return DateTimeFormatter.ofPattern(pattern + (withTime ? ", HH:mm:ss" : ""), locale);
    }

    private void validateLink(String value, boolean support) {
        try {
            URI uri = URI.create(value);
            String scheme = uri.getScheme();
            boolean web = ("https".equalsIgnoreCase(scheme) || "http".equalsIgnoreCase(scheme))
                    && uri.getHost() != null && uri.getRawUserInfo() == null;
            boolean mail = support && "mailto".equalsIgnoreCase(scheme)
                    && uri.getRawSchemeSpecificPart().matches(EMAIL_PATTERN)
                    && uri.getRawQuery() == null && uri.getRawFragment() == null
                    && !uri.getRawSchemeSpecificPart().contains("?");
            if ((!web && !mail) || value.chars().anyMatch(c -> Character.isWhitespace(c) || Character.isISOControl(c)))
                throw new IllegalArgumentException("Invalid email link");
        } catch (IllegalArgumentException ignored) {
            // Do not include URLs carrying tokens in exception messages.
            throw new IllegalArgumentException("Invalid email link");
        }
    }

    private void validateVariables(Map<String, String> variables, Set<String> required, Set<String> optional) {
        if (!variables.keySet().containsAll(required)) throw new IllegalArgumentException("Missing email variable");
        for (Map.Entry<String, String> entry : variables.entrySet()) {
            if ((!required.contains(entry.getKey()) && !optional.contains(entry.getKey()))
                    || entry.getValue() == null || entry.getValue().length() > 2048) {
                throw new IllegalArgumentException("Invalid email variable");
            }
        }
    }

    private TemplateSpec specification(EmailTemplate template) {
        return switch (template) {
            case FARM_NOTIFICATION -> new TemplateSpec(Set.of("actionUrl"), Set.of(), Set.of(), Set.of());
            case VACCINATION_REVIEW_NOTICE -> new TemplateSpec(Set.of("sessionId"), Set.of(), Set.of(), Set.of());
            case PASSWORD_RESET -> new TemplateSpec(Set.of(), Set.of(), Set.of("token"), Set.of("actionUrl"));
            case PASSWORD_RESET_NOTICE -> new TemplateSpec(Set.of("supportUrl"), Set.of(), Set.of(), Set.of());
            case FARM_EMAIL_VERIFICATION, ACCOUNT_EMAIL_VERIFICATION ->
                    new TemplateSpec(Set.of(), Set.of(), Set.of("actionUrl"), Set.of());
            case SECURITY_EVENT_NOTICE -> new TemplateSpec(Set.of("event", "supportUrl"), Set.of(), Set.of(), Set.of());
            case WORKER_INVITATION, MEMBERSHIP_INVITATION -> new TemplateSpec(Set.of("farmName"), Set.of(), Set.of("actionUrl"), Set.of());
            case PAYMENT_RECEIPT -> new TemplateSpec(Set.of("planName", "amount", "currency", "reference", "appliedAt"),
                    Set.of("effectiveAt"), Set.of(), Set.of());
            case SUBSCRIPTION_CANCELLATION_SCHEDULED -> new TemplateSpec(Set.of("planName", "effectiveAt"), Set.of("nextAccessState"), Set.of(), Set.of());
            case SUBSCRIPTION_LIFECYCLE_RESOLVED -> new TemplateSpec(Set.of("status", "planName", "effectiveAt"), Set.of("changeType", "nextAccessState"), Set.of(), Set.of());
            case SUBSCRIPTION_EXPIRY_REMINDER -> new TemplateSpec(Set.of("planName", "expiryAt", "days"), Set.of("renewalPrice", "downgradeAt", "nextAccessState"), Set.of(), Set.of());
            case SUPPORT_TICKET_RECEIPT, SUPPORT_TICKET_PLATFORM_NOTICE -> new TemplateSpec(Set.of("ticketId", "ticketUrl"), Set.of(), Set.of(), Set.of());
            case SUPPORT_TICKET_UPDATE -> new TemplateSpec(Set.of("ticketId", "status", "ticketUrl"), Set.of(), Set.of(), Set.of());
            case PLATFORM_PAYMENT_REVIEW -> new TemplateSpec(Set.of("amount", "currency", "actionUrl"), Set.of(), Set.of(), Set.of());
        };
    }

    private record TemplateSpec(Set<String> plainRequired, Set<String> plainOptional,
                                Set<String> secretRequired, Set<String> secretOptional) {}
}
