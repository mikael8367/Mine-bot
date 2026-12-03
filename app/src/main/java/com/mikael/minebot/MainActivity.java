package com.mikael.minebot;

import android.app.Activity;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.os.Bundle;
import android.text.InputType;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(18, 24, 33);
    private static final int TEXT = Color.rgb(235, 240, 245);
    private static final String PREFS = "profile";
    private LinearLayout content;
    private SharedPreferences preferences;
    private String currentTab = "home";
    private EditText hostField, portField, nameField;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        preferences = getSharedPreferences(PREFS, MODE_PRIVATE);
        if (state != null) currentTab = state.getString("tab", "home");
        showScreen();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        super.onSaveInstanceState(state);
        state.putString("tab", currentTab);
        if (hostField != null && "settings".equals(currentTab)) {
            state.putString("draftHost", hostField.getText().toString());
            state.putString("draftPort", portField.getText().toString());
            state.putString("draftName", nameField.getText().toString());
        }
    }

    @Override protected void onRestoreInstanceState(Bundle state) {
        super.onRestoreInstanceState(state);
        if ("settings".equals(currentTab) && state.containsKey("draftHost")) {
            hostField.setText(state.getString("draftHost", ""));
            portField.setText(state.getString("draftPort", ""));
            nameField.setText(state.getString("draftName", ""));
        }
    }

    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value); view.setTextColor(TEXT); view.setTextSize(size);
        view.setPadding(0, dp(8), 0, dp(8));
        return view;
    }
    private Button button(String label) {
        Button view = new Button(this);
        view.setText(label); view.setAllCaps(false); view.setMinHeight(dp(48));
        return view;
    }
    private void showScreen() {
        hostField = null; portField = null; nameField = null;
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL); root.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setPadding(dp(20), dp(16), dp(20), dp(20));
        scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout nav = new LinearLayout(this);
        nav.setGravity(Gravity.CENTER); nav.setPadding(dp(8), dp(4), dp(8), dp(4));
        Button home = button("Início"); Button settings = button("Configurações");
        home.setEnabled(!"home".equals(currentTab));
        settings.setEnabled(!"settings".equals(currentTab));
        home.setOnClickListener(v -> navigate("home"));
        settings.setOnClickListener(v -> navigate("settings"));
        nav.addView(home, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(settings, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(nav); setContentView(root);
        if ("settings".equals(currentTab)) showSettings(); else showHome();
    }
    private void navigate(String tab) {
        View focused = getCurrentFocus();
        if (focused != null) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        currentTab = tab; showScreen();
    }
    private void showHome() {
        content.addView(text("Mine-bot", 28));
        content.addView(text("Base para um aplicativo de bots em servidores de Minecraft.", 16));
        content.addView(text("Status: conexão ainda não implementada", 16));
        String host = preferences.getString("host", "");
        if (host.isEmpty()) {
            content.addView(text("Nenhum servidor configurado. Abra Configurações para salvar um perfil local.", 16));
        } else {
            content.addView(text("Perfil salvo", 20));
            content.addView(text("Servidor: " + host + ":" + preferences.getInt("port", 25565), 16));
            content.addView(text("Nome: " + preferences.getString("name", ""), 16));
        }
        content.addView(text("Esta versão ainda não conecta nem inicia bots. Não há autenticação ou suporte a versões de Minecraft implementados.", 14));
    }
    private EditText field(String hint, String value, int inputType) {
        EditText edit = new EditText(this);
        edit.setSingleLine(true); edit.setTextColor(TEXT); edit.setHintTextColor(Color.LTGRAY);
        edit.setHint(hint); edit.setContentDescription(hint); edit.setInputType(inputType); edit.setText(value);
        content.addView(edit, new LinearLayout.LayoutParams(-1, -2));
        return edit;
    }
    private void showSettings() {
        content.addView(text("Configurações", 24));
        content.addView(text("Perfil local do servidor", 16));
        hostField = field("Endereço ou IP do servidor", preferences.getString("host", ""), InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        portField = field("Porta", String.valueOf(preferences.getInt("port", 25565)), InputType.TYPE_CLASS_NUMBER);
        nameField = field("Nome do bot", preferences.getString("name", ""), InputType.TYPE_CLASS_TEXT);
        TextView note = text("Não insira senhas. Este perfil é armazenado somente neste aparelho.", 14);
        content.addView(note);
        Button save = button("Salvar perfil");
        save.setOnClickListener(v -> saveProfile());
        content.addView(save);
    }
    private void saveProfile() {
        String host = hostField.getText().toString().trim();
        String name = nameField.getText().toString().trim();
        String portText = portField.getText().toString().trim();
        if (host.isEmpty() || host.length() > 253 || host.matches(".*\\s+.*") || host.contains("://")) {
            hostField.setError("Informe um endereço ou IP válido, sem protocolo ou espaços."); hostField.requestFocus(); return;
        }
        int port;
        try { port = Integer.parseInt(portText); }
        catch (NumberFormatException e) { portField.setError("Informe uma porta entre 1 e 65535."); portField.requestFocus(); return; }
        if (port < 1 || port > 65535) { portField.setError("Informe uma porta entre 1 e 65535."); portField.requestFocus(); return; }
        if (!name.matches("[A-Za-z0-9_]{1,16}")) {
            nameField.setError("Use de 1 a 16 letras sem acento, números ou _."); nameField.requestFocus(); return;
        }
        preferences.edit().putString("host", host).putInt("port", port).putString("name", name).apply();
        navigate("home");
    }
}
