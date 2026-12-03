package com.mikael.minebot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import android.view.Gravity;
import android.view.View;
import android.view.WindowManager;
import android.view.inputmethod.InputMethodManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.Spinner;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Date;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

public final class MainActivity extends Activity {
    private static final int BG = Color.rgb(18, 24, 33);
    private static final int SURFACE = Color.rgb(29, 38, 51);
    private static final int TEXT = Color.rgb(235, 240, 245);
    private static final int MUTED = Color.rgb(177, 190, 204);
    private static final String TAB_HOME = "home";
    private static final String TAB_BOTS = "bots";
    private static final String TAB_LOGS = "logs";
    private static final String LOG_PREFERENCES = "minebot_local_events";
    private static final String LOGS_KEY = "events_json";
    private static final int MAX_LOG_EVENTS = 100;
    private static final String CUSTOM = "Personalizada…";
    private static final String[] VERSIONS = {"1.8.9", "1.12.2", "1.16.5", "1.18.2", "1.19.4", "1.20.1", "1.20.4", "1.21.1", CUSTOM};

    private ProfileStore profileStore;
    private List<BotProfile> profiles = new ArrayList<>();
    private String storeError;
    private String currentTab = TAB_HOME;
    private LinearLayout content;
    private SharedPreferences logPreferences;
    private final List<LogEvent> logEvents = new ArrayList<>();
    private boolean logStorageAvailable;
    private String logStorageError;
    // Persist form data separately from views; changing tabs does not discard a draft.
    private String draftId, draftName = "", draftHost = "", draftPort = "25565", draftVersion = "1.21.1", draftCustomVersion = "", draftBedrockVersion = "1.21.1", draftEdition = "JAVA";
    private boolean draftDirty;
    private boolean customVersionSelected;
    private EditText nameField, hostField, portField, customVersionField, bedrockVersionField;
    private Spinner versionSpinner, editionSpinner;

    private static final class LogEvent {
        final long timestamp;
        final String code;
        LogEvent(long timestamp, String code) { this.timestamp = timestamp; this.code = code; }
    }

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        getWindow().setStatusBarColor(BG);
        getWindow().setNavigationBarColor(BG);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        loadLogEvents();
        if (state == null) recordLogEvent("APP_OPENED");
        try {
            profileStore = new ProfileStore(this);
        } catch (RuntimeException e) {
            profileStore = null;
            storeError = e.getMessage() == null ? "falha ao abrir armazenamento" : e.getMessage();
            recordLogEvent("PROFILE_READ_FAILED");
        }
        if (state != null) {
            String savedTab = state.getString("tab");
            currentTab = TAB_BOTS.equals(savedTab) ? TAB_BOTS : TAB_LOGS.equals(savedTab) ? TAB_LOGS : TAB_HOME;
            draftId = state.getString("draftId");
            draftName = state.getString("draftName", "");
            draftHost = state.getString("draftHost", "");
            draftPort = state.getString("draftPort", "25565");
            draftVersion = state.getString("draftVersion", "1.21.1");
            draftCustomVersion = state.getString("draftCustomVersion", "");
            draftBedrockVersion = state.getString("draftBedrockVersion", "1.21.1");
            draftEdition = state.getString("draftEdition", "JAVA");
            if (!"BEDROCK".equals(draftEdition)) draftEdition = "JAVA";
            draftDirty = state.getBoolean("draftDirty", false);
            customVersionSelected = state.getBoolean("customVersionSelected", false);
        }
        showScreen();
    }

    @Override protected void onSaveInstanceState(Bundle state) {
        captureDraft();
        state.putString("tab", currentTab);
        state.putString("draftId", draftId);
        state.putString("draftName", draftName);
        state.putString("draftHost", draftHost);
        state.putString("draftPort", draftPort);
        state.putString("draftVersion", draftVersion);
        state.putString("draftCustomVersion", draftCustomVersion);
        state.putString("draftBedrockVersion", draftBedrockVersion);
        state.putString("draftEdition", draftEdition);
        state.putBoolean("draftDirty", draftDirty);
        state.putBoolean("customVersionSelected", customVersionSelected);
        super.onSaveInstanceState(state);
    }

    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String value, int size) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextColor(TEXT); v.setTextSize(size); v.setPadding(0, dp(6), 0, dp(6));
        return v;
    }
    private Button button(String label) {
        Button v = new Button(this); v.setText(label); v.setAllCaps(false); v.setMinHeight(dp(48)); return v;
    }
    private LinearLayout vertical() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout card() {
        LinearLayout v = vertical(); v.setPadding(dp(14), dp(10), dp(14), dp(10));
        GradientDrawable bg = new GradientDrawable(); bg.setColor(SURFACE); bg.setCornerRadius(dp(12)); v.setBackground(bg); return v;
    }
    private void addBlock(View v) {
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(-1, -2); p.bottomMargin = dp(12); content.addView(v, p);
    }

    private boolean loadProfiles() {
        if (profileStore == null) {
            try {
                profileStore = new ProfileStore(this);
            } catch (RuntimeException e) {
                storeError = e.getMessage() == null ? "armazenamento indisponível" : e.getMessage();
                profiles = new ArrayList<>();
                recordLogEvent("PROFILE_READ_FAILED");
                return false;
            }
        }
        try {
            List<BotProfile> loaded = profileStore.load();
            if (loaded == null) throw new IllegalStateException("A lista retornada é nula.");
            profiles = new ArrayList<>(loaded); storeError = null; return true;
        } catch (RuntimeException e) {
            profiles = new ArrayList<>(); storeError = e.getMessage();
            if (storeError == null || storeError.trim().isEmpty()) storeError = "erro sem detalhe";
            recordLogEvent("PROFILE_READ_FAILED");
            return false;
        }
    }

    private void showScreen() {
        nameField = null; hostField = null; portField = null; customVersionField = null; bedrockVersionField = null;
        versionSpinner = null; editionSpinner = null;
        loadProfiles();
        LinearLayout root = vertical(); root.setBackgroundColor(BG);
        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        content = vertical(); content.setPadding(dp(20), dp(16), dp(20), dp(18)); scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        LinearLayout nav = new LinearLayout(this); nav.setGravity(Gravity.CENTER); nav.setPadding(dp(10), dp(4), dp(10), dp(4)); nav.setBackgroundColor(SURFACE);
        Button home = button("Início"), bots = button("Bots"), logs = button("Logs");
        home.setEnabled(!TAB_HOME.equals(currentTab)); bots.setEnabled(!TAB_BOTS.equals(currentTab)); logs.setEnabled(!TAB_LOGS.equals(currentTab));
        home.setOnClickListener(v -> navigate(TAB_HOME)); bots.setOnClickListener(v -> navigate(TAB_BOTS)); logs.setOnClickListener(v -> navigate(TAB_LOGS));
        nav.addView(home, new LinearLayout.LayoutParams(0, -2, 1)); nav.addView(bots, new LinearLayout.LayoutParams(0, -2, 1));
        nav.addView(logs, new LinearLayout.LayoutParams(0, -2, 1));
        root.addView(nav); setContentView(root);
        if (TAB_BOTS.equals(currentTab)) showBots(); else if (TAB_LOGS.equals(currentTab)) showLogs(); else showHome();
    }

    private void navigate(String tab) {
        captureDraft();
        View focused = getCurrentFocus();
        if (focused != null) {
            InputMethodManager keyboard = (InputMethodManager) getSystemService(INPUT_METHOD_SERVICE);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(focused.getWindowToken(), 0);
        }
        currentTab = tab; showScreen();
    }

    private void showStoreError() {
        if (storeError == null) return;
        LinearLayout box = card();
        box.addView(text("Não foi possível ler os perfis locais. Nenhuma alteração será feita enquanto a leitura falhar.", 15));
        box.addView(text("Detalhe: " + storeError, 13));
        Button retry = button("Tentar novamente"); retry.setOnClickListener(v -> showScreen()); box.addView(retry); addBlock(box);
    }

    private void showHome() {
        content.addView(text("Mine-bot", 28));
        content.addView(text("Perfis locais para organizar configurações de servidores.", 16));
        LinearLayout summary = card(); summary.addView(text("Perfis salvos: " + profiles.size(), 20));
        summary.addView(text("Um perfil é somente uma configuração local — não representa um bot conectado.", 15));
        Button open = button("Ver e gerenciar perfis"); open.setOnClickListener(v -> navigate(TAB_BOTS)); summary.addView(open); addBlock(summary);
        showStoreError();
        content.addView(text("A conexão e a execução de bots ainda não foram implementadas. A versão é apenas configuração; não há login nem campo de senha.", 14));
    }

    private void showLogs() {
        content.addView(text("Logs", 26));
        content.addView(text("Eventos locais do próprio aplicativo. Ainda não há eventos do motor de jogo, que não foi integrado.", 15));
        if (logStorageError != null) {
            LinearLayout warning = card();
            warning.addView(text(logStorageError, 14));
            addBlock(warning);
        }
        if (logEvents.isEmpty()) {
            addBlock(text(logStorageAvailable ? "Nenhum evento registrado ainda." : "Os registros locais não estão disponíveis.", 15));
            return;
        }
        for (int i = logEvents.size() - 1; i >= 0; i--) {
            LogEvent event = logEvents.get(i);
            String when = new SimpleDateFormat("dd/MM/yyyy HH:mm", new Locale("pt", "BR")).format(new Date(event.timestamp));
            LinearLayout item = card();
            item.addView(text(eventLabel(event.code), 16));
            item.addView(text(when, 13));
            addBlock(item);
        }
    }

    private void loadLogEvents() {
        logEvents.clear();
        try {
            logPreferences = getSharedPreferences(LOG_PREFERENCES, MODE_PRIVATE);
            if (logPreferences == null) throw new IllegalStateException();
            if (!logPreferences.contains(LOGS_KEY)) {
                logStorageAvailable = true;
                logStorageError = null;
                return;
            }
            String raw = logPreferences.getString(LOGS_KEY, null);
            if (raw == null) throw new IllegalStateException();
            JSONArray stored = new JSONArray(raw);
            for (int i = 0; i < stored.length(); i++) {
                JSONObject item = stored.optJSONObject(i);
                if (item == null) throw new IllegalStateException();
                String code = item.optString("event", null);
                long timestamp = item.optLong("time", -1L);
                if (code == null || timestamp < 0) throw new IllegalStateException();
                logEvents.add(new LogEvent(timestamp, code));
            }
            logStorageAvailable = true;
            logStorageError = null;
        } catch (Exception e) {
            // Keep the stored value untouched if it cannot be read or parsed.
            logEvents.clear();
            logStorageAvailable = false;
            logStorageError = "Não foi possível ler os registros locais. Os dados existentes não foram alterados.";
        }
    }

    private void recordLogEvent(String code) {
        if (!logStorageAvailable || logPreferences == null) return;
        logEvents.add(new LogEvent(System.currentTimeMillis(), code));
        while (logEvents.size() > MAX_LOG_EVENTS) logEvents.remove(0);
        try {
            JSONArray stored = new JSONArray();
            for (LogEvent event : logEvents) {
                JSONObject item = new JSONObject();
                item.put("time", event.timestamp);
                item.put("event", event.code);
                stored.put(item);
            }
            if (!logPreferences.edit().putString(LOGS_KEY, stored.toString()).commit()) throw new IllegalStateException();
        } catch (Exception e) {
            logStorageAvailable = false;
            logStorageError = "Não foi possível salvar os registros locais.";
        }
    }

    private String eventLabel(String code) {
        if ("APP_OPENED".equals(code)) return "Aplicativo aberto";
        if ("PROFILE_CREATED".equals(code)) return "Perfil criado";
        if ("PROFILE_UPDATED".equals(code)) return "Perfil editado e salvo";
        if ("PROFILE_EDIT_STARTED".equals(code)) return "Edição de perfil iniciada";
        if ("PROFILE_DELETED".equals(code)) return "Perfil excluído";
        if ("PROFILE_READ_FAILED".equals(code)) return "Falha ao ler os perfis locais";
        if ("PROFILE_SAVE_FAILED".equals(code)) return "Falha ao salvar um perfil";
        if ("PROFILE_DELETE_FAILED".equals(code)) return "Falha ao excluir um perfil";
        return "Evento local registrado";
    }

    private void showBots() {
        content.addView(text("Bots e perfis", 26));
        content.addView(text("Gerencie vários perfis locais. Eles não são bots conectados.", 15));
        showStoreError();
        if (storeError == null && profiles.isEmpty()) addBlock(text("Ainda não há perfis. Use o formulário abaixo para criar o primeiro.", 15));
        if (storeError == null) for (BotProfile profile : profiles) {
            if (profile == null) {
                LinearLayout broken = card(); broken.addView(text("Registro inválido: não é possível editá-lo ou excluí-lo.", 14)); addBlock(broken);
            } else showProfile(profile);
        }
        LinearLayout form = card(); form.addView(text(draftId == null ? "Criar perfil" : "Editar perfil", 20));
        if (draftDirty) form.addView(text("Rascunho não salvo. Ele permanece ao trocar de aba ou girar a tela.", 13));
        nameField = field(form, "Nome do bot", "Java: 1–16 ASCII; Bedrock: 1–32 caracteres", draftName, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        hostField = field(form, "Endereço/IP do servidor", "Domínio ou IP, sem protocolo nem porta", draftHost, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_URI);
        portField = field(form, "Porta", "1 a 65535", draftPort, InputType.TYPE_CLASS_NUMBER);
        form.addView(text("Edição", 14));
        editionSpinner = new Spinner(this);
        String[] editions = {"JAVA", "BEDROCK"};
        ArrayAdapter<String> editionAdapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, Arrays.asList(editions));
        editionAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); editionSpinner.setAdapter(editionAdapter);
        final String initialEdition = "BEDROCK".equals(draftEdition) ? "BEDROCK" : "JAVA";
        final int initialEditionSelection = "BEDROCK".equals(initialEdition) ? 1 : 0;
        editionSpinner.setSelection(initialEditionSelection);
        form.addView(editionSpinner, new LinearLayout.LayoutParams(-1, -2));
        form.addView(text("Versão do Minecraft (somente configuração)", 14));
        versionSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, Arrays.asList(VERSIONS));
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item); versionSpinner.setAdapter(adapter);
        final int initialSelection = customVersionSelected ? VERSIONS.length - 1 : indexOfVersion(draftVersion);
        customVersionSelected = initialSelection == VERSIONS.length - 1;
        versionSpinner.setSelection(initialSelection);
        form.addView(versionSpinner, new LinearLayout.LayoutParams(-1, -2));
        customVersionField = field(form, "Versão Java personalizada", "Digite a versão desejada", draftCustomVersion, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        bedrockVersionField = field(form, "Versão Bedrock personalizada", "Digite a versão desejada", draftBedrockVersion, InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_VISIBLE_PASSWORD);
        boolean bedrockInitially = "BEDROCK".equals(initialEdition);
        versionSpinner.setVisibility(bedrockInitially ? View.GONE : View.VISIBLE);
        customVersionField.setVisibility(!bedrockInitially && initialSelection == VERSIONS.length - 1 ? View.VISIBLE : View.GONE);
        bedrockVersionField.setVisibility(bedrockInitially ? View.VISIBLE : View.GONE);
        if (draftId != null && draftVersion.isEmpty() && !bedrockInitially) form.addView(text("Este perfil legado não tinha versão registrada. Deixe vazio para preservar esse estado ou escolha uma versão.", 13));
        versionSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                boolean custom = position == VERSIONS.length - 1;
                customVersionSelected = custom;
                customVersionField.setVisibility(!"BEDROCK".equals(draftEdition) && custom ? View.VISIBLE : View.GONE);
                if (!custom) draftVersion = VERSIONS[position];
                if (position != initialSelection) draftDirty = true;
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        editionSpinner.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            @Override public void onItemSelected(AdapterView<?> parent, View view, int position, long id) {
                draftEdition = editions[position];
                boolean bedrock = "BEDROCK".equals(draftEdition);
                versionSpinner.setVisibility(bedrock ? View.GONE : View.VISIBLE);
                customVersionField.setVisibility(!bedrock && customVersionSelected ? View.VISIBLE : View.GONE);
                bedrockVersionField.setVisibility(bedrock ? View.VISIBLE : View.GONE);
                if (position != initialEditionSelection) draftDirty = true;
            }
            @Override public void onNothingSelected(AdapterView<?> parent) { }
        });
        form.addView(text("Java: nome de 1–16 letras ASCII, números ou _. Bedrock: 1–32 caracteres, sem controles nem espaços nas extremidades. Não informe senhas.", 13));
        Button save = button(draftId == null ? "Salvar novo perfil" : "Salvar alterações"); save.setOnClickListener(v -> saveProfile()); form.addView(save);
        if (draftId != null) {
            Button cancel = button("Cancelar edição"); cancel.setOnClickListener(v -> confirmDiscard("Descartar o rascunho de edição?", this::resetDraftAndRefresh)); form.addView(cancel);
        }
        addBlock(form);
    }

    private int indexOfVersion(String version) {
        for (int i = 0; i < VERSIONS.length - 1; i++) if (VERSIONS[i].equals(version)) return i;
        return VERSIONS.length - 1;
    }

    private void showProfile(BotProfile p) {
        LinearLayout item = card();
        item.addView(text(p.name == null ? "(sem nome)" : p.name, 19));
        item.addView(text("Edição: " + (p.edition == null ? "JAVA" : p.edition), 14));
        item.addView(text("Servidor: " + (p.host == null ? "(sem endereço)" : p.host) + ":" + p.port, 15));
        item.addView(text("Versão configurada: " + (p.version == null ? "(sem versão)" : p.version), 14));
        LinearLayout actions = new LinearLayout(this); Button edit = button("Editar"), delete = button("Excluir");
        boolean canAct = p.id != null && !p.id.isEmpty() && storeError == null;
        edit.setEnabled(canAct); delete.setEnabled(canAct);
        edit.setOnClickListener(v -> requestEdit(p)); delete.setOnClickListener(v -> confirmDelete(p));
        actions.addView(edit, new LinearLayout.LayoutParams(0, -2, 1)); actions.addView(delete, new LinearLayout.LayoutParams(0, -2, 1)); item.addView(actions); addBlock(item);
    }

    private EditText field(LinearLayout parent, String label, String hint, String value, int inputType) {
        parent.addView(text(label, 14)); EditText edit = new EditText(this);
        edit.setSingleLine(true); edit.setTextColor(TEXT); edit.setHintTextColor(MUTED); edit.setHint(hint);
        edit.setContentDescription(label + ". " + hint); edit.setInputType(inputType); edit.setText(value == null ? "" : value);
        edit.addTextChangedListener(new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                draftDirty = true;
                String valueNow = s.toString();
                if ("Nome do bot".equals(label)) draftName = valueNow;
                else if ("Endereço/IP do servidor".equals(label)) draftHost = valueNow;
                else if ("Porta".equals(label)) draftPort = valueNow;
                else if ("Versão Java personalizada".equals(label)) draftCustomVersion = valueNow;
                else if ("Versão Bedrock personalizada".equals(label)) draftBedrockVersion = valueNow;
            }
            @Override public void afterTextChanged(Editable s) { }
        });
        parent.addView(edit, new LinearLayout.LayoutParams(-1, -2)); return edit;
    }

    private void captureDraft() {
        if (nameField != null) draftName = nameField.getText().toString();
        if (hostField != null) draftHost = hostField.getText().toString();
        if (portField != null) draftPort = portField.getText().toString();
        if (customVersionField != null) draftCustomVersion = customVersionField.getText().toString();
        if (bedrockVersionField != null) draftBedrockVersion = bedrockVersionField.getText().toString();
        if (editionSpinner != null) {
            int editionPosition = editionSpinner.getSelectedItemPosition();
            draftEdition = editionPosition == 1 ? "BEDROCK" : "JAVA";
        }
        if (versionSpinner != null) {
            int position = versionSpinner.getSelectedItemPosition();
            if (position >= 0 && position < VERSIONS.length - 1) draftVersion = VERSIONS[position];
            else if (position == VERSIONS.length - 1 && !draftCustomVersion.trim().isEmpty()) draftVersion = draftCustomVersion.trim();
        }
    }

    private void saveProfile() {
        captureDraft();
        if (!loadProfiles()) { showScreen(); toast("Não foi possível ler os perfis; nada foi salvo."); return; }
        boolean bedrock = "BEDROCK".equals(draftEdition);
        if (bedrock ? !validBedrockName(draftName) : draftName == null || !draftName.matches("[A-Za-z0-9_]{1,16}")) {
            nameField.setError(bedrock ? "Use 1–32 caracteres sem controles nem espaços nas extremidades." : "Use 1–16 letras ASCII, números ou _."); nameField.requestFocus(); return;
        }
        if (!validHost(draftHost)) { hostField.setError("Informe domínio/IP sem espaços, protocolo ou porta."); hostField.requestFocus(); return; }
        if (draftPort == null || !draftPort.matches("[0-9]{1,5}")) { portField.setError("Informe uma porta entre 1 e 65535."); portField.requestFocus(); return; }
        int port;
        try { port = Integer.parseInt(draftPort); } catch (NumberFormatException e) { portField.setError("Informe uma porta entre 1 e 65535."); portField.requestFocus(); return; }
        if (port < 1 || port > 65535) { portField.setError("Informe uma porta entre 1 e 65535."); portField.requestFocus(); return; }
        String version = bedrock ? (draftBedrockVersion == null ? "" : draftBedrockVersion.trim())
                : versionSpinner.getSelectedItemPosition() == VERSIONS.length - 1
                ? draftCustomVersion.trim() : VERSIONS[versionSpinner.getSelectedItemPosition()];
        boolean keepUnknownLegacyVersion = !bedrock && version.isEmpty() && draftId != null;
        if ((!keepUnknownLegacyVersion && version.isEmpty()) || !validVersion(version)) {
            EditText invalidVersionField = bedrock ? bedrockVersionField : customVersionField;
            invalidVersionField.setError("Digite uma versão sem espaços, até 64 caracteres."); invalidVersionField.requestFocus(); return;
        }
        String id = draftId == null ? UUID.randomUUID().toString() : draftId;
        final BotProfile profile;
        try { profile = new BotProfile(id, draftName, draftHost, port, version, bedrock ? "BEDROCK" : "JAVA"); }
        catch (IllegalArgumentException e) { toast("Os dados do perfil são inválidos; o rascunho foi mantido."); return; }
        try {
            if (!profileStore.save(profile)) { recordLogEvent("PROFILE_SAVE_FAILED"); toast("Não foi possível salvar o perfil."); return; }
            recordLogEvent(draftId == null ? "PROFILE_CREATED" : "PROFILE_UPDATED");
            resetDraft(); toast("Perfil salvo localmente."); showScreen();
        } catch (RuntimeException e) { recordLogEvent("PROFILE_SAVE_FAILED"); toast("Falha ao salvar. O rascunho foi mantido."); }
    }

    private boolean validBedrockName(String name) {
        if (name == null || name.isEmpty() || name.codePointCount(0, name.length()) > 32) return false;
        int first = name.codePointAt(0), last = name.codePointBefore(name.length());
        if (Character.isWhitespace(first) || Character.isSpaceChar(first)
                || Character.isWhitespace(last) || Character.isSpaceChar(last)) return false;
        for (int offset = 0; offset < name.length();) {
            int codePoint = name.codePointAt(offset);
            if (Character.isISOControl(codePoint)) return false;
            offset += Character.charCount(codePoint);
        }
        return true;
    }

    private boolean validVersion(String version) {
        if (version == null || version.length() > 64) return false;
        for (int i = 0; i < version.length(); i++) {
            char c = version.charAt(i);
            if (Character.isWhitespace(c) || Character.isISOControl(c)) return false;
        }
        return true;
    }

    private boolean validHost(String host) {
        if (host == null || host.isEmpty() || host.length() > 253 || host.matches(".*\\s+.*") || host.contains("://") || host.contains("/") || host.contains("\\") || host.contains("@") || host.contains("?") || host.contains("#")) return false;
        // Colon is allowed only as part of an IPv6 literal; ports must be entered separately.
        if (host.startsWith("[") || host.endsWith("]")) return host.matches("\\[[0-9A-Fa-f:.%]+\\]") && host.indexOf(':') >= 0;
        if (host.indexOf(':') >= 0) return host.matches("[0-9A-Fa-f:.%]+") && host.indexOf(':') != host.lastIndexOf(':');
        return host.matches("[A-Za-z0-9](?:[A-Za-z0-9.-]*[A-Za-z0-9])?");
    }

    private void requestEdit(BotProfile profile) {
        if (draftDirty) {
            new AlertDialog.Builder(this).setTitle("Rascunho não salvo")
                    .setMessage("Descartar o rascunho atual e abrir este perfil para edição?")
                    .setNegativeButton("Continuar editando rascunho", (d, w) -> { })
                    .setPositiveButton("Descartar e editar", (d, w) -> beginEdit(profile)).show();
        } else beginEdit(profile);
    }

    private void beginEdit(BotProfile profile) {
        draftId = profile.id;
        draftName = profile.name == null ? "" : profile.name;
        draftHost = profile.host == null ? "" : profile.host;
        draftPort = String.valueOf(profile.port);
        draftEdition = "BEDROCK".equals(profile.edition) ? "BEDROCK" : "JAVA";
        if ("BEDROCK".equals(draftEdition)) {
            draftVersion = "1.21.1";
            draftCustomVersion = "";
            draftBedrockVersion = profile.version == null ? "" : profile.version;
            customVersionSelected = false;
        } else {
            draftVersion = profile.version == null ? "" : profile.version;
            customVersionSelected = indexOfVersion(draftVersion) == VERSIONS.length - 1;
            draftCustomVersion = customVersionSelected ? draftVersion : "";
            draftBedrockVersion = "1.21.1";
        }
        draftDirty = false;
        recordLogEvent("PROFILE_EDIT_STARTED");
        showScreen();
        content.post(() -> {
            if (content.getParent() instanceof ScrollView) {
                ((ScrollView) content.getParent()).fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private void confirmDelete(BotProfile profile) {
        String message = "Excluir o perfil " + (profile.name == null ? "sem nome" : profile.name) + " deste aparelho? Esta ação não pode ser desfeita.";
        if (draftDirty && profile.id.equals(draftId)) message += " As alterações ainda não salvas deste perfil também serão descartadas.";
        new AlertDialog.Builder(this).setTitle("Excluir perfil?").setMessage(message)
                .setNegativeButton("Cancelar", (d, w) -> { })
                .setPositiveButton("Excluir", (d, w) -> deleteProfile(profile)).show();
    }

    private void deleteProfile(BotProfile profile) {
        if (!loadProfiles()) { showScreen(); toast("Falha de leitura; perfil não foi excluído."); return; }
        try {
            if (!profileStore.delete(profile.id)) { recordLogEvent("PROFILE_DELETE_FAILED"); toast("Não foi possível excluir o perfil."); return; }
            if (profile.id.equals(draftId)) resetDraft();
            recordLogEvent("PROFILE_DELETED");
            toast("Perfil excluído."); showScreen();
        } catch (RuntimeException e) { recordLogEvent("PROFILE_DELETE_FAILED"); toast("Falha ao excluir o perfil."); }
    }

    private void confirmDiscard(String message, Runnable action) {
        if (!draftDirty) { action.run(); return; }
        new AlertDialog.Builder(this).setTitle("Descartar rascunho?").setMessage(message)
                .setNegativeButton("Manter rascunho", (d, w) -> { })
                .setPositiveButton("Descartar", (d, w) -> action.run()).show();
    }

    private void resetDraftAndRefresh() { resetDraft(); showScreen(); }

    private void resetDraft() {
        draftId = null; draftName = ""; draftHost = ""; draftPort = "25565";
        draftVersion = "1.21.1"; draftCustomVersion = ""; draftBedrockVersion = "1.21.1"; draftEdition = "JAVA";
        draftDirty = false; customVersionSelected = false;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
}
