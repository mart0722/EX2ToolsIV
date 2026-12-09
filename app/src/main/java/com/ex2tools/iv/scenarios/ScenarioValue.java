package com.ex2tools.iv.scenarios;

import android.content.Context;

import java.util.Locale;

/** Подстановка переменных и простые выражения для сценариев. */
public final class ScenarioValue {

    private ScenarioValue() {
    }

    /** Подставляет {переменные} и, если получилась арифметика, вычисляет её. */
    public static String resolve(Context c, ScenarioContext ctx, String raw) {
        if (raw == null) return "";
        String expanded = substitute(c, ctx, raw);
        String trimmed = expanded.trim();
        if (trimmed.isEmpty()) return "";
        if (isArithmetic(trimmed)) {
            Double value = evaluate(trimmed);
            if (value != null) return format(value);
        }
        return expanded;
    }

    public static String substitute(Context c, ScenarioContext ctx, String raw) {
        if (raw == null) return "";
        StringBuilder out = new StringBuilder(raw.length());
        int index = 0;
        while (index < raw.length()) {
            char ch = raw.charAt(index);
            if (ch != '{') {
                out.append(ch);
                index++;
                continue;
            }
            int close = raw.indexOf('}', index + 1);
            if (close < 0) {
                out.append(raw.substring(index));
                break;
            }
            String name = raw.substring(index + 1, close);
            if (isVariableName(name)) {
                String value = ctx == null ? "" : ctx.get(c, name);
                out.append(value == null ? "" : value);
                index = close + 1;
            } else {
                out.append(ch);
                index++;
            }
        }
        return out.toString();
    }

    public static boolean compare(String left, String op, String right) {
        String a = left == null ? "" : left;
        String b = right == null ? "" : right;
        String operator = op == null ? "=" : op.trim();
        if ("contains".equalsIgnoreCase(operator)) {
            return a.contains(b);
        }
        Double na = number(a);
        Double nb = number(b);
        int cmp;
        if (na != null && nb != null) {
            cmp = Double.compare(na, nb);
        } else {
            cmp = a.trim().compareToIgnoreCase(b.trim());
        }
        switch (operator) {
            case "=":
            case "==":
                return cmp == 0;
            case "!=":
            case "<>":
                return cmp != 0;
            case ">":
                return cmp > 0;
            case "<":
                return cmp < 0;
            case ">=":
                return cmp >= 0;
            case "<=":
                return cmp <= 0;
            default:
                return false;
        }
    }

    public static Double number(String raw) {
        if (raw == null) return null;
        String value = raw.trim().replace(',', '.');
        if (value.isEmpty()) return null;
        try {
            return Double.parseDouble(value);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static int intValue(String raw, int fallback) {
        Double value = number(raw);
        return value == null ? fallback : (int) Math.round(value);
    }

    public static float floatValue(String raw, float fallback) {
        Double value = number(raw);
        return value == null ? fallback : value.floatValue();
    }

    public static boolean boolValue(String raw, boolean fallback) {
        if (raw == null) return fallback;
        String value = raw.trim().toLowerCase(Locale.ROOT);
        switch (value) {
            case "true":
            case "1":
            case "on":
            case "yes":
            case "вкл":
            case "да":
                return true;
            case "false":
            case "0":
            case "off":
            case "no":
            case "выкл":
            case "нет":
                return false;
            default:
                return fallback;
        }
    }

    private static boolean isVariableName(String name) {
        if (name == null || name.isEmpty()) return false;
        char first = name.charAt(0);
        if (!(Character.isLetter(first) || first == '_')) return false;
        for (int i = 1; i < name.length(); i++) {
            char ch = name.charAt(i);
            if (!(Character.isLetterOrDigit(ch) || ch == '_')) return false;
        }
        return true;
    }

    private static boolean isArithmetic(String text) {
        boolean operator = false;
        for (int i = 0; i < text.length(); i++) {
            char ch = text.charAt(i);
            if (ch >= '0' && ch <= '9') continue;
            if (ch == '.' || ch == ' ' || ch == '\t') continue;
            if (ch == '(' || ch == ')' || ch == '+' || ch == '*' || ch == '/'
                    || ch == '%') {
                operator = true;
                continue;
            }
            if (ch == '-' && i > 0) {
                operator = true;
                continue;
            }
            return false;
        }
        return operator;
    }

    private static String format(double value) {
        if (!Double.isFinite(value)) return "";
        if (Math.abs(value - Math.rint(value)) < 0.0000001) {
            return String.valueOf((long) Math.rint(value));
        }
        String text = String.format(Locale.US, "%.4f", value);
        while (text.endsWith("0")) text = text.substring(0, text.length() - 1);
        if (text.endsWith(".")) text = text.substring(0, text.length() - 1);
        return text;
    }

    private static Double evaluate(String raw) {
        Parser parser = new Parser(raw);
        try {
            double value = parser.expression();
            parser.skipSpaces();
            if (parser.pos != raw.length()) return null;
            return value;
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static final class Parser {
        private final String src;
        private int pos;

        Parser(String src) {
            this.src = src;
        }

        double expression() {
            double value = term();
            while (true) {
                skipSpaces();
                if (eat('+')) value += term();
                else if (eat('-')) value -= term();
                else return value;
            }
        }

        double term() {
            double value = factor();
            while (true) {
                skipSpaces();
                if (eat('*')) value *= factor();
                else if (eat('/')) value /= factor();
                else if (eat('%')) value %= factor();
                else return value;
            }
        }

        double factor() {
            skipSpaces();
            if (eat('-')) return -factor();
            if (eat('+')) return factor();
            if (eat('(')) {
                double value = expression();
                skipSpaces();
                if (!eat(')')) throw new IllegalArgumentException(")");
                return value;
            }
            int start = pos;
            while (pos < src.length()
                    && (Character.isDigit(src.charAt(pos)) || src.charAt(pos) == '.')) {
                pos++;
            }
            if (start == pos) throw new IllegalArgumentException("number");
            return Double.parseDouble(src.substring(start, pos));
        }

        boolean eat(char ch) {
            skipSpaces();
            if (pos < src.length() && src.charAt(pos) == ch) {
                pos++;
                return true;
            }
            return false;
        }

        void skipSpaces() {
            while (pos < src.length() && Character.isWhitespace(src.charAt(pos))) pos++;
        }
    }
}
