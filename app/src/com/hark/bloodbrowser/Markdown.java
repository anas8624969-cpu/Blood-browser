package com.hark.bloodbrowser;

import android.graphics.Typeface;
import android.text.SpannableStringBuilder;
import android.text.Spanned;
import android.text.TextPaint;
import android.text.style.BulletSpan;
import android.text.style.ClickableSpan;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.view.View;

/** A deliberately small Markdown renderer: headings, links, images (as labels), bold, code, lists, quotes. */
final class Markdown {
    interface LinkHandler { void open(String href); }

    private Markdown() { }

    static CharSequence render(String md, final LinkHandler handler) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean inCode = false;
        for (String rawLine : md.split("\n", -1)) {
            String line = rawLine;
            if (line.trim().startsWith("```")) { inCode = !inCode; continue; }
            int start = out.length();
            if (inCode) {
                out.append(line).append('\n');
                out.setSpan(new TypefaceSpan("monospace"), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                continue;
            }
            int level = 0;
            while (level < line.length() && level < 6 && line.charAt(level) == '#') level++;
            if (level > 0 && level < line.length() && line.charAt(level) == ' ') {
                inline(out, line.substring(level + 1), handler);
                out.setSpan(new StyleSpan(Typeface.BOLD), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                float size = level == 1 ? 1.5f : level == 2 ? 1.3f : 1.12f;
                out.setSpan(new RelativeSizeSpan(size), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.append('\n');
                continue;
            }
            String t = line.replaceFirst("^\\s+", "");
            if (t.startsWith("- ") || t.startsWith("* ") || t.startsWith("+ ")) {
                inline(out, t.substring(2), handler);
                out.setSpan(new BulletSpan(24), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.append('\n');
                continue;
            }
            if (t.startsWith(">")) {
                inline(out, t.substring(1).trim(), handler);
                out.setSpan(new ForegroundColorSpan(0xFF666666), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.setSpan(new StyleSpan(Typeface.ITALIC), start, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                out.append('\n');
                continue;
            }
            if (t.matches("^(-{3,}|\\*{3,}|_{3,})$")) { out.append("────────\n"); continue; }
            inline(out, line, handler);
            out.append('\n');
        }
        return out;
    }

    /** Inline spans: ![alt](src), [text](href), **bold**, `code`. */
    private static void inline(SpannableStringBuilder out, String s, LinkHandler handler) {
        int i = 0;
        int n = s.length();
        while (i < n) {
            char c = s.charAt(i);
            if (c == '\\' && i + 1 < n) { out.append(s.charAt(i + 1)); i += 2; continue; }
            boolean image = c == '!' && i + 1 < n && s.charAt(i + 1) == '[';
            if (c == '[' || image) {
                int open = image ? i + 1 : i;
                int close = matchBracket(s, open);
                if (close > 0 && close + 1 < n && s.charAt(close + 1) == '(') {
                    int end = s.indexOf(')', close + 2);
                    int depth = 0;
                    for (int k = close + 2; k < n; k++) {
                        char ch = s.charAt(k);
                        if (ch == '(') depth++;
                        else if (ch == ')') { if (depth == 0) { end = k; break; } depth--; }
                    }
                    if (end > 0) {
                        String label = s.substring(open + 1, close);
                        String target = s.substring(close + 2, end).trim();
                        int sp = target.indexOf(' ');
                        if (sp > 0) target = target.substring(0, sp);
                        if (target.startsWith("<") && target.endsWith(">")) target = target.substring(1, target.length() - 1);
                        if (image) {
                            int st = out.length();
                            out.append(label.isEmpty() ? "[image]" : "[image: " + label + "]");
                            out.setSpan(new ForegroundColorSpan(0xFF888888), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        } else {
                            int st = out.length();
                            inline(out, label.isEmpty() ? target : label, handler);
                            if (out.length() == st) out.append(target);
                            final String href = target;
                            out.setSpan(new ClickableSpan() {
                                @Override public void onClick(View w) { handler.open(href); }
                                @Override public void updateDrawState(TextPaint p) {
                                    p.setColor(0xFFB00020);
                                    p.setUnderlineText(true);
                                }
                            }, st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                        }
                        i = end + 1;
                        continue;
                    }
                }
            }
            if (c == '*' && i + 1 < n && s.charAt(i + 1) == '*') {
                int end = s.indexOf("**", i + 2);
                if (end > i + 2) {
                    int st = out.length();
                    inline(out, s.substring(i + 2, end), handler);
                    out.setSpan(new StyleSpan(Typeface.BOLD), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 2;
                    continue;
                }
            }
            if (c == '`') {
                int end = s.indexOf('`', i + 1);
                if (end > i) {
                    int st = out.length();
                    out.append(s, i + 1, end);
                    out.setSpan(new TypefaceSpan("monospace"), st, out.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                    i = end + 1;
                    continue;
                }
            }
            out.append(c);
            i++;
        }
    }

    private static int matchBracket(String s, int open) {
        int depth = 0;
        for (int k = open; k < s.length(); k++) {
            char ch = s.charAt(k);
            if (ch == '\\') { k++; continue; }
            if (ch == '[') depth++;
            else if (ch == ']') { depth--; if (depth == 0) return k; }
        }
        return -1;
    }
}
