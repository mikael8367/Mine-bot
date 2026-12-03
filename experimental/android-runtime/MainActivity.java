package com.mikael.minebot;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.os.Bundle;
import android.os.Build;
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
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ImageView;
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
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

public final class MainActivity extends Activity {
    // Palette based on the supplied Mine-bot mockup: near-black canvas, graphite cards, gold actions.
    private static final int BG = Color.rgb(16, 17, 19);
    private static final int SURFACE = Color.rgb(30, 31, 34);
    private static final int SURFACE_RAISED = Color.rgb(39, 40, 43);
    private static final int OUTLINE = Color.rgb(57, 58, 61);
    private static final int ACCENT = Color.rgb(245, 186, 33);
    private static final int ACCENT_DARK = Color.rgb(31, 26, 13);
    private static final int TEXT = Color.rgb(242, 242, 240);
    private static final int MUTED = Color.rgb(164, 165, 167);
    private static final int DANGER = Color.rgb(219, 103, 91);
    private static final String TAB_HOME = "home";
    private static final String TAB_BOTS = "bots";
    private static final String TAB_SETTINGS = "settings";
    private static final String TAB_LOGS = "logs";
    private static final String LOG_PREFERENCES = "minebot_local_events";
    private static final String LOGS_KEY = "events_json";
    /** Contract mirrored by BotRuntimeService; controls remain fail-closed until a bridge is registered. */
    public static final String ACTION_START_BOT = BotRuntimeService.ACTION_START_BOT;
    public static final String ACTION_STOP_BOT = BotRuntimeService.ACTION_STOP_BOT;
    public static final String ACTION_RUNTIME_EVENT = BotRuntimeService.ACTION_RUNTIME_EVENT;
    public static final String EXTRA_PROFILE_ID = BotRuntimeService.EXTRA_PROFILE_ID;
    public static final String EXTRA_NAME = BotRuntimeService.EXTRA_NAME;
    public static final String EXTRA_HOST = BotRuntimeService.EXTRA_HOST;
    public static final String EXTRA_PORT = BotRuntimeService.EXTRA_PORT;
    public static final String EXTRA_VERSION = BotRuntimeService.EXTRA_VERSION;
    public static final String EXTRA_EDITION = BotRuntimeService.EXTRA_EDITION;
    public static final String EXTRA_AUTO_RECONNECT = BotRuntimeService.EXTRA_AUTO_RECONNECT;
    public static final String EXTRA_EVENT = BotRuntimeService.EXTRA_EVENT;
    public static final String EXTRA_STATE = BotRuntimeService.EXTRA_STATE;
    /** Fail closed: the service bridge interface exists, but this app registers no runtime factory. */
    private static final boolean BOT_COMMANDS_SUPPORTED = false;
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
    private final Map<String, String> runtimeStates = new HashMap<>();
    private boolean runtimeReceiverRegistered;
    private final BroadcastReceiver runtimeReceiver = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) { receiveRuntimeEvent(intent); }
    };
    // Persist form data separately from views; changing tabs does not discard a draft.
    private String draftId, draftName = "", draftHost = "", draftPort = "25565", draftVersion = "1.21.1", draftCustomVersion = "", draftBedrockVersion = "1.21.1", draftEdition = "JAVA";
    private boolean draftDirty;
    private boolean draftAutoReconnect;
    private boolean customVersionSelected;
    private EditText nameField, hostField, portField, customVersionField, bedrockVersionField;
    private Spinner versionSpinner, editionSpinner;
    private CheckBox reconnectCheckBox;

    private static final class LogEvent {
        final long timestamp;
        final String code;
        final String profileId;
        LogEvent(long timestamp, String code) { this(timestamp, code, null); }
        LogEvent(long timestamp, String code, String profileId) {
            this.timestamp = timestamp; this.code = code; this.profileId = profileId;
        }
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
            currentTab = TAB_BOTS.equals(savedTab) ? TAB_BOTS
                    : TAB_SETTINGS.equals(savedTab) ? TAB_SETTINGS
                    : TAB_LOGS.equals(savedTab) ? TAB_LOGS : TAB_HOME;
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
            draftAutoReconnect = state.getBoolean("draftAutoReconnect", false);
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
        state.putBoolean("draftAutoReconnect", draftAutoReconnect);
        state.putBoolean("customVersionSelected", customVersionSelected);
        super.onSaveInstanceState(state);
    }

    @Override protected void onResume() {
        super.onResume();
        if (runtimeReceiverRegistered) return;
        IntentFilter filter = new IntentFilter(ACTION_RUNTIME_EVENT);
        try {
            if (Build.VERSION.SDK_INT >= 33) registerReceiver(runtimeReceiver, filter, Context.RECEIVER_NOT_EXPORTED);
            else registerReceiver(runtimeReceiver, filter);
            runtimeReceiverRegistered = true;
        } catch (RuntimeException e) {
            toast("Não foi possível receber eventos do runtime.");
        }
    }

    @Override protected void onPause() {
        if (runtimeReceiverRegistered) {
            try { unregisterReceiver(runtimeReceiver); }
            catch (IllegalArgumentException ignored) { }
            runtimeReceiverRegistered = false;
        }
        super.onPause();
    }

    /** Accept allowlisted engine/service events only; never persist free-form payloads or messages. */
    private void receiveRuntimeEvent(Intent intent) {
        if (intent == null || !ACTION_RUNTIME_EVENT.equals(intent.getAction())) return;
        String profileId = intent.getStringExtra(EXTRA_PROFILE_ID);
        String event = intent.getStringExtra(EXTRA_EVENT);
        if (!isRuntimeEvent(event) && !isServiceEvent(event)) return;
        if (profileId != null) {
            if (!isUuid(profileId) || !hasSavedProfile(profileId)) return;
        } else if (!isServiceEvent(event)) {
            return; // Engine events must identify the saved profile they came from.
        }

        if (isRuntimeEvent(event)) {
            String state = intent.getStringExtra(EXTRA_STATE);
            if (isRuntimeState(state)) runtimeStates.put(profileId, state);
            else runtimeStates.remove(profileId); // An engine event with no valid state invalidates stale state.
        } else if (profileId != null && clearsRuntimeState(event)) {
            runtimeStates.remove(profileId);
        }
        recordLogEvent(event, profileId);
        if (isServiceError(event)) toast(eventLabel(event));
        captureDraft();
        // Do not rebuild an in-progress form while a runtime event arrives.
        if (!TAB_BOTS.equals(currentTab) || !draftDirty) showScreen();
    }

    private boolean hasSavedProfile(String profileId) {
        for (BotProfile profile : profiles) {
            if (profile != null && profileId.equals(profile.id)) return true;
        }
        return false;
    }

    private boolean isUuid(String value) {
        if (value == null) return false;
        try { BotProfile.requireUuid(value); return true; }
        catch (IllegalArgumentException ignored) { return false; }
    }

    private boolean isRuntimeEvent(String value) {
        if (value == null || !value.startsWith("RUNTIME_") || value.length() < 9 || value.length() > 64) return false;
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            if (!((c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || c == '_')) return false;
        }
        return true;
    }

    /** Service-level errors have stable codes; message/eventJson extras are intentionally ignored. */
    private boolean isServiceEvent(String value) {
        return "SERVICE_SHUTTING_DOWN".equals(value) || "SERVICE_COMMAND_REJECTED".equals(value)
                || "SERVICE_DUPLICATE_START".equals(value) || "SERVICE_RUNTIME_UNAVAILABLE".equals(value)
                || "SERVICE_RUNTIME_START_FAILED".equals(value) || "SERVICE_RUNTIME_STOP_FAILED".equals(value)
                || "SERVICE_BOT_NOT_RUNNING".equals(value) || "SERVICE_BRIDGE_PROTOCOL_ERROR".equals(value);
    }

    private boolean isServiceError(String value) {
        return isServiceEvent(value) && !"SERVICE_DUPLICATE_START".equals(value);
    }

    private boolean clearsRuntimeState(String value) {
        return "SERVICE_RUNTIME_UNAVAILABLE".equals(value)
                || "SERVICE_RUNTIME_START_FAILED".equals(value)
                || "SERVICE_BOT_NOT_RUNNING".equals(value);
    }

    private boolean isRuntimeState(String value) {
        return "starting".equals(value) || "connecting".equals(value) || "connected".equals(value)
                || "spawned".equals(value) || "disconnected".equals(value) || "kicked".equals(value)
                || "reconnecting".equals(value) || "error".equals(value) || "stopping".equals(value)
                || "stopped".equals(value) || "authentication_required".equals(value);
    }

    /** Sends only the profile fields required by the service; no credentials or tokens exist here. */
    private void sendBotCommand(BotProfile profile, boolean start) {
        if (!BOT_COMMANDS_SUPPORTED || profile == null) {
            toast("Comandos desativados: falta registrar o runtime de bots neste app.");
            return;
        }
        Intent command = new Intent(this, BotRuntimeService.class)
                .setAction(start ? ACTION_START_BOT : ACTION_STOP_BOT)
                .putExtra(EXTRA_PROFILE_ID, profile.id)
                .putExtra(EXTRA_NAME, profile.name)
                .putExtra(EXTRA_HOST, profile.host)
                .putExtra(EXTRA_PORT, profile.port)
                .putExtra(EXTRA_VERSION, profile.version)
                .putExtra(EXTRA_EDITION, profile.edition)
                .putExtra(EXTRA_AUTO_RECONNECT, profile.autoReconnect);
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(command);
            else startService(command);
        } catch (RuntimeException e) {
            toast("Não foi possível enviar o comando ao serviço.");
        }
    }

    private int dp(int n) { return (int) (n * getResources().getDisplayMetrics().density + 0.5f); }
    private TextView text(String value, int size) {
        TextView v = new TextView(this);
        v.setText(value); v.setTextColor(TEXT); v.setTextSize(size); v.setPadding(0, dp(5), 0, dp(5));
        v.setIncludeFontPadding(true);
        return v;
    }
    private GradientDrawable shape(int color, int radius, int strokeColor) {
        GradientDrawable bg = new GradientDrawable();
        bg.setColor(color); bg.setCornerRadius(dp(radius));
        if (strokeColor != Color.TRANSPARENT) bg.setStroke(dp(1), strokeColor);
        return bg;
    }
    private Button button(String label) {
        Button v = new Button(this); v.setText(label); v.setAllCaps(false);
        v.setTextColor(ACCENT_DARK); v.setTextSize(14); v.setTypeface(null, android.graphics.Typeface.BOLD);
        v.setMinHeight(dp(46)); v.setPadding(dp(14), dp(7), dp(14), dp(7));
        v.setBackground(shape(ACCENT, 12, Color.TRANSPARENT)); v.setElevation(0);
        return v;
    }
    private Button quietButton(String label) {
        Button v = button(label); v.setTextColor(TEXT); v.setBackground(shape(SURFACE_RAISED, 12, OUTLINE)); return v;
    }
    private ArrayAdapter<String> spinnerAdapter(String[] values) {
        return new ArrayAdapter<String>(this, android.R.layout.simple_spinner_item, Arrays.asList(values)) {
            @Override public View getView(int position, View convertView, android.view.ViewGroup parent) {
                TextView item = (TextView) super.getView(position, convertView, parent);
                item.setTextColor(TEXT); item.setTextSize(14); item.setPadding(dp(12), dp(10), dp(12), dp(10));
                return item;
            }
            @Override public View getDropDownView(int position, View convertView, android.view.ViewGroup parent) {
                TextView item = (TextView) super.getDropDownView(position, convertView, parent);
                item.setTextColor(TEXT); item.setTextSize(14); item.setPadding(dp(14), dp(12), dp(14), dp(12));
                item.setBackgroundColor(SURFACE_RAISED);
                return item;
            }
        };
    }
    private LinearLayout vertical() { LinearLayout v = new LinearLayout(this); v.setOrientation(LinearLayout.VERTICAL); return v; }
    private LinearLayout card() {
        LinearLayout v = vertical(); v.setPadding(dp(16), dp(13), dp(16), dp(13));
        v.setBackground(shape(SURFACE, 16, OUTLINE)); return v;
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
        versionSpinner = null; editionSpinner = null; reconnectCheckBox = null;
        loadProfiles();
        LinearLayout root = vertical(); root.setBackgroundColor(BG);

        LinearLayout header = new LinearLayout(this); header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(18), dp(10), dp(16), dp(10)); header.setBackgroundColor(BG);
        ImageView logo = new ImageView(this); logo.setImageResource(R.drawable.ic_mine_bot);
        logo.setContentDescription("Ícone do Mine-bot");
        LinearLayout.LayoutParams logoParams = new LinearLayout.LayoutParams(dp(42), dp(42));
        logoParams.rightMargin = dp(12); header.addView(logo, logoParams);
        LinearLayout brand = vertical();
        TextView title = text("Mine-bot", 20); title.setTypeface(null, android.graphics.Typeface.BOLD); title.setPadding(0, 0, 0, 0);
        TextView subtitle = text("Perfis locais", 12); subtitle.setTextColor(MUTED); subtitle.setPadding(0, 0, 0, 0);
        brand.addView(title); brand.addView(subtitle);
        header.addView(brand, new LinearLayout.LayoutParams(0, -2, 1));
        Button settings = quietButton("⚙"); settings.setTextSize(21); settings.setContentDescription("Servidores e configurações");
        settings.setMinWidth(dp(48)); settings.setOnClickListener(v -> navigate(TAB_SETTINGS));
        header.addView(settings, new LinearLayout.LayoutParams(dp(48), dp(46)));
        root.addView(header, new LinearLayout.LayoutParams(-1, -2));

        ScrollView scroll = new ScrollView(this); scroll.setFillViewport(true);
        scroll.setClipToPadding(false);
        content = vertical(); content.setPadding(dp(18), dp(12), dp(18), dp(18)); scroll.addView(content);
        root.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout nav = new LinearLayout(this); nav.setGravity(Gravity.CENTER); nav.setPadding(dp(7), dp(6), dp(7), dp(6));
        nav.setBackgroundColor(SURFACE); nav.setElevation(dp(5));
        addNavItem(nav, "⌂\nInício", TAB_HOME, "Início");
        addNavItem(nav, "▦\nBots", TAB_BOTS, "Bots");
        addNavItem(nav, "⚙\nServidores", TAB_SETTINGS, "Servidores e configurações");
        addNavItem(nav, "≡\nLogs", TAB_LOGS, "Logs");
        root.addView(nav, new LinearLayout.LayoutParams(-1, -2));
        setContentView(root);
        root.setAlpha(0f); root.animate().alpha(1f).setDuration(180).start();
        if (TAB_BOTS.equals(currentTab)) showBots();
        else if (TAB_SETTINGS.equals(currentTab)) showSettings();
        else if (TAB_LOGS.equals(currentTab)) showLogs();
        else showHome();
    }

    private void addNavItem(LinearLayout nav, String label, String tab, String description) {
        TextView item = new TextView(this); item.setText(label); item.setGravity(Gravity.CENTER);
        item.setTextSize(11); item.setLineSpacing(0f, 0.95f); item.setContentDescription(description);
        boolean selected = tab.equals(currentTab);
        item.setTextColor(selected ? ACCENT : MUTED);
        item.setTypeface(null, selected ? android.graphics.Typeface.BOLD : android.graphics.Typeface.NORMAL);
        item.setPadding(dp(2), dp(7), dp(2), dp(7));
        item.setBackground(shape(selected ? ACCENT_DARK : Color.TRANSPARENT, 12,
                selected ? Color.rgb(106, 80, 18) : Color.TRANSPARENT));
        item.setOnClickListener(v -> { if (!selected) navigate(tab); });
        nav.addView(item, new LinearLayout.LayoutParams(0, dp(54), 1));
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

    private String runtimeSummary() {
        boolean observed = false;
        String lastState = null;
        for (BotProfile profile : profiles) {
            if (profile == null || profile.id == null) continue;
            String state = runtimeStates.get(profile.id);
            if (state == null) continue;
            observed = true;
            lastState = state;
            if ("connecting".equals(state) || "connected".equals(state) || "spawned".equals(state))
                return "Runtime " + state;
        }
        if (!observed) return "Sem status real";
        return "Runtime " + (lastState == null ? "indisponível" : lastState);
    }

    private void showHome() {
        TextView greeting = text("Painel", 26); greeting.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(greeting);
        TextView intro = text("Gerencie seus perfis de servidor em um só lugar.", 14); intro.setTextColor(MUTED); content.addView(intro);

        LinearLayout status = card();
        LinearLayout statusLine = new LinearLayout(this); statusLine.setGravity(Gravity.CENTER_VERTICAL);
        TextView marker = text("●", 18); marker.setTextColor(ACCENT); marker.setPadding(0, 0, dp(10), 0);
        statusLine.addView(marker);
        TextView stopped = text(runtimeSummary(), 20); stopped.setTypeface(null, android.graphics.Typeface.BOLD); statusLine.addView(stopped);
        status.addView(statusLine);
        TextView explanation = text("O motor ainda não está integrado ao app Android.", 13);
        explanation.setTextColor(MUTED); status.addView(explanation);
        View divider = new View(this); divider.setBackgroundColor(OUTLINE);
        LinearLayout.LayoutParams dividerParams = new LinearLayout.LayoutParams(-1, dp(1)); dividerParams.topMargin = dp(8); dividerParams.bottomMargin = dp(8);
        status.addView(divider, dividerParams);
        TextView count = text("PERFIS SALVOS    " + (storeError == null ? String.valueOf(profiles.size()) : "Indisponível"), 13);
        count.setTextColor(ACCENT); count.setTypeface(null, android.graphics.Typeface.BOLD); status.addView(count);
        Button open = button("Gerenciar perfis"); open.setOnClickListener(v -> navigate(TAB_BOTS)); status.addView(open);
        addBlock(status);

        showStoreError();
        if (storeError == null && !profiles.isEmpty()) {
            TextView section = text("Perfis recentes", 18); section.setTypeface(null, android.graphics.Typeface.BOLD); content.addView(section);
            int shown = Math.min(3, profiles.size());
            for (int i = 0; i < shown; i++) {
                BotProfile profile = profiles.get(i);
                LinearLayout item = card();
                item.addView(text(profile == null || profile.name == null ? "Perfil inválido" : profile.name, 16));
                if (profile != null) {
                    TextView info = text(("BEDROCK".equals(profile.edition) ? "Bedrock" : "Java") + "  •  "
                            + (profile.host == null ? "sem endereço" : profile.host) + ":" + profile.port, 13);
                    info.setTextColor(MUTED); item.addView(info);
                    TextView local = text("Configuração local · desconectado", 12); local.setTextColor(MUTED); item.addView(local);
                }
                addBlock(item);
            }
        }
    }

    private void showSettings() {
        TextView heading = text("Servidores e configurações", 24); heading.setTypeface(null, android.graphics.Typeface.BOLD);
        content.addView(heading);
        TextView intro = text("Estado atual do aplicativo", 14); intro.setTextColor(MUTED); content.addView(intro);
        LinearLayout connection = card();
        connection.addView(text("Conexão", 18));
        TextView state = text(runtimeSummary(), 15); state.setTextColor(ACCENT); connection.addView(state);
        TextView note = text("O motor e a execução em segundo plano ainda não foram integrados ao app.", 13);
        note.setTextColor(MUTED); connection.addView(note); addBlock(connection);
        LinearLayout local = card();
        local.addView(text("Perfis neste aparelho", 18));
        TextView count = text(storeError == null
                ? profiles.size() + (profiles.size() == 1 ? " perfil salvo" : " perfis salvos")
                : "Não foi possível ler os perfis salvos.", 14);
        count.setTextColor(MUTED); local.addView(count);
        Button manage = button("Abrir perfis"); manage.setOnClickListener(v -> navigate(TAB_BOTS)); local.addView(manage);
        addBlock(local);
        showStoreError();
        LinearLayout privacy = card();
        privacy.addView(text("Privacidade", 17));
        TextView privacyText = text("As configurações são armazenadas localmente. Não informe senhas nos perfis.", 13);
        privacyText.setTextColor(MUTED); privacy.addView(privacyText); addBlock(privacy);
    }

    private void showLogs() {
        TextView heading = text("Logs", 26); heading.setTypeface(null, android.graphics.Typeface.BOLD); content.addView(heading);
        TextView subtitle = text("Eventos reais recebidos do runtime e ações locais (sem payloads sensíveis).", 14); subtitle.setTextColor(MUTED); content.addView(subtitle);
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
            item.addView(text(eventLabel(event.code) + eventProfileLabel(event.profileId), 16));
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
                String profileId = null;
                if (item.has("profileId")) {
                    Object storedId = item.get("profileId");
                    if (!(storedId instanceof String) || !isUuid((String) storedId)) throw new IllegalStateException();
                    profileId = (String) storedId;
                }
                if (code == null || timestamp < 0) throw new IllegalStateException();
                logEvents.add(new LogEvent(timestamp, code, profileId));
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

    private void recordLogEvent(String code) { recordLogEvent(code, null); }

    private void recordLogEvent(String code, String profileId) {
        if (!logStorageAvailable || logPreferences == null) return;
        logEvents.add(new LogEvent(System.currentTimeMillis(), code, profileId));
        while (logEvents.size() > MAX_LOG_EVENTS) logEvents.remove(0);
        try {
            JSONArray stored = new JSONArray();
            for (LogEvent event : logEvents) {
                JSONObject item = new JSONObject();
                item.put("time", event.timestamp);
                item.put("event", event.code);
                if (event.profileId != null) item.put("profileId", event.profileId);
                stored.put(item);
            }
            if (!logPreferences.edit().putString(LOGS_KEY, stored.toString()).commit()) throw new IllegalStateException();
        } catch (Exception e) {
            logStorageAvailable = false;
            logStorageError = "Não foi possível salvar os registros locais.";
        }
    }

    private String eventProfileLabel(String profileId) {
        if (profileId == null) return "";
        for (BotProfile profile : profiles) {
            if (profile != null && profileId.equals(profile.id)) return " · " + profile.name;
        }
        return " · perfil " + profileId.substring(0, 8);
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
        if ("RUNTIME_STARTING".equals(code)) return "Runtime iniciou tentativa de conexão";
        if ("RUNTIME_CONNECTED".equals(code)) return "Runtime confirmou conexão";
        if ("RUNTIME_SPAWNED".equals(code)) return "Bot entrou no mundo (spawn)";
        if ("RUNTIME_DISCONNECTED".equals(code)) return "Runtime confirmou desconexão";
        if ("RUNTIME_KICKED".equals(code)) return "Servidor expulsou o bot";
        if ("RUNTIME_RECONNECTING".equals(code)) return "Runtime iniciou reconexão";
        if ("RUNTIME_ERROR".equals(code)) return "Runtime reportou erro";
        if ("RUNTIME_STOPPING".equals(code)) return "Runtime está parando o bot";
        if ("RUNTIME_STOPPED".equals(code)) return "Runtime confirmou bot parado";
        if ("RUNTIME_AUTHENTICATION_REQUIRED".equals(code)) return "Runtime solicitou autenticação";
        if ("SERVICE_SHUTTING_DOWN".equals(code)) return "Serviço está encerrando; comando não processado";
        if ("SERVICE_COMMAND_REJECTED".equals(code)) return "Serviço rejeitou o comando";
        if ("SERVICE_DUPLICATE_START".equals(code)) return "Bot já está sob gerenciamento do serviço";
        if ("SERVICE_RUNTIME_UNAVAILABLE".equals(code)) return "Runtime de bots indisponível";
        if ("SERVICE_RUNTIME_START_FAILED".equals(code)) return "Falha ao iniciar o runtime do bot";
        if ("SERVICE_RUNTIME_STOP_FAILED".equals(code)) return "Falha ao parar o runtime do bot";
        if ("SERVICE_BOT_NOT_RUNNING".equals(code)) return "Bot não está sendo executado pelo serviço";
        if ("SERVICE_BRIDGE_PROTOCOL_ERROR".equals(code)) return "Runtime enviou evento incompatível";
        if (isRuntimeEvent(code)) return "Evento do runtime: " + code;
        return "Evento local registrado";
    }

    private void showBots() {
        TextView heading = text("Bots", 26); heading.setTypeface(null, android.graphics.Typeface.BOLD); content.addView(heading);
        TextView subtitle = text("Perfis locais de Java e Bedrock. Não indicam bots conectados.", 14); subtitle.setTextColor(MUTED); content.addView(subtitle);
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
        ArrayAdapter<String> editionAdapter = spinnerAdapter(editions);
        editionAdapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        editionSpinner.setBackground(shape(SURFACE_RAISED, 11, OUTLINE));
        editionSpinner.setPadding(dp(8), 0, dp(8), 0); editionSpinner.setAdapter(editionAdapter);
        final String initialEdition = "BEDROCK".equals(draftEdition) ? "BEDROCK" : "JAVA";
        final int initialEditionSelection = "BEDROCK".equals(initialEdition) ? 1 : 0;
        editionSpinner.setSelection(initialEditionSelection);
        form.addView(editionSpinner, new LinearLayout.LayoutParams(-1, -2));
        form.addView(text("Versão do Minecraft (somente configuração)", 14));
        versionSpinner = new Spinner(this);
        ArrayAdapter<String> adapter = spinnerAdapter(VERSIONS);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        versionSpinner.setBackground(shape(SURFACE_RAISED, 11, OUTLINE));
        versionSpinner.setPadding(dp(8), 0, dp(8), 0); versionSpinner.setAdapter(adapter);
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
        reconnectCheckBox = new CheckBox(this);
        reconnectCheckBox.setText("Reconexão automática (opcional)");
        reconnectCheckBox.setTextColor(TEXT);
        reconnectCheckBox.setChecked(draftAutoReconnect);
        reconnectCheckBox.setOnCheckedChangeListener((buttonView, checked) -> { draftAutoReconnect = checked; draftDirty = true; });
        form.addView(reconnectCheckBox, new LinearLayout.LayoutParams(-1, -2));
        form.addView(text("Preferência do perfil; só terá efeito quando o runtime real consumir o comando. Java nome 1–16 ASCII; Bedrock 1–32 caracteres. Não informe senhas.", 13));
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
        item.addView(text("Reconexão automática: " + (p.autoReconnect ? "ativada no perfil" : "desativada"), 13));
        String observedState = runtimeStates.get(p.id);
        item.addView(text(observedState == null ? "Runtime: nenhum estado real recebido" : "Runtime: " + observedState, 13));
        TextView runtimeNote = text("Iniciar/parar desativado: o serviço não tem uma fábrica BotRuntimeBridge registrada neste app.", 12); runtimeNote.setTextColor(MUTED); item.addView(runtimeNote);
        LinearLayout runtimeActions = new LinearLayout(this);
        Button startBot = quietButton("Iniciar bot"); Button stopBot = quietButton("Parar bot");
        startBot.setEnabled(BOT_COMMANDS_SUPPORTED); stopBot.setEnabled(BOT_COMMANDS_SUPPORTED);
        startBot.setOnClickListener(v -> sendBotCommand(p, true));
        stopBot.setOnClickListener(v -> sendBotCommand(p, false));
        runtimeActions.addView(startBot, new LinearLayout.LayoutParams(0, -2, 1));
        runtimeActions.addView(stopBot, new LinearLayout.LayoutParams(0, -2, 1)); item.addView(runtimeActions);
        LinearLayout actions = new LinearLayout(this); Button edit = quietButton("Editar"), delete = quietButton("Excluir");
        delete.setTextColor(DANGER); delete.setBackground(shape(SURFACE_RAISED, 12, Color.rgb(111, 57, 52)));
        boolean canAct = p.id != null && !p.id.isEmpty() && storeError == null;
        edit.setEnabled(canAct); delete.setEnabled(canAct);
        edit.setOnClickListener(v -> requestEdit(p)); delete.setOnClickListener(v -> confirmDelete(p));
        actions.addView(edit, new LinearLayout.LayoutParams(0, -2, 1)); actions.addView(delete, new LinearLayout.LayoutParams(0, -2, 1)); item.addView(actions); addBlock(item);
    }

    private EditText field(LinearLayout parent, String label, String hint, String value, int inputType) {
        TextView fieldLabel = text(label, 13); fieldLabel.setTextColor(MUTED); parent.addView(fieldLabel);
        EditText edit = new EditText(this);
        edit.setSingleLine(true); edit.setTextColor(TEXT); edit.setHintTextColor(MUTED); edit.setHint(hint);
        edit.setTextSize(15); edit.setPadding(dp(13), dp(9), dp(13), dp(9));
        edit.setBackground(shape(SURFACE_RAISED, 11, OUTLINE));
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
        if (reconnectCheckBox != null) draftAutoReconnect = reconnectCheckBox.isChecked();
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
        try { profile = new BotProfile(id, draftName, draftHost, port, version, bedrock ? "BEDROCK" : "JAVA", draftAutoReconnect); }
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
        draftAutoReconnect = profile.autoReconnect;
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
        draftAutoReconnect = false;
        draftDirty = false; customVersionSelected = false;
    }

    private void toast(String message) { Toast.makeText(this, message, Toast.LENGTH_LONG).show(); }
}
