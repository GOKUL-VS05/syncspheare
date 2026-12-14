package com.syncsphere.android;

import android.app.*;
import android.content.*;
import android.content.ComponentName;
import android.content.ServiceConnection;
import android.media.projection.MediaProjection;
import android.media.projection.MediaProjectionConfig;
import android.media.projection.MediaProjectionManager;
import android.os.*;
import android.provider.Settings;
import android.net.Uri;
import android.view.*;
import android.widget.*;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.graphics.Color;
import android.graphics.Bitmap;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.text.Editable;
import android.text.InputType;
import android.text.TextWatcher;
import androidx.core.content.ContextCompat;
import com.google.zxing.integration.android.IntentIntegrator;
import com.google.zxing.integration.android.IntentResult;
import org.json.JSONObject;
import org.json.JSONArray;
import org.webrtc.*;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ConcurrentLinkedQueue;

public class MainActivity extends Activity {
    private static final int CAPTURE_REQUEST=4101;
    private static final int QR_SCAN_REQUEST=49374;
    private static final int FILE_PICK_REQUEST=4202;
    private static final int NOTIFICATION_PERMISSION_REQUEST=7301;
    private static final int CONNECTION_NOTIFICATION_ID=7302;
    private static final int STORAGE_PERMISSION_REQUEST=7305;
    private static final int TRANSFER_NOTIFICATION_PERMISSION_REQUEST=7306;
    private static final String CONNECTION_NOTIFICATION_CHANNEL="syncsphere_connection_requests";
    private static final String QUICK_SHARE_NOTIFICATION_CHANNEL="syncsphere_quick_share";
    private static final int FILE_RECEIVED_NOTIFICATION_ID=2103;
    static final String EXTRA_CONNECT_REQUEST_ID="connectRequestId";
    static final String EXTRA_CONNECT_DEVICE_NAME="connectDeviceName";
    static final String EXTRA_CONNECT_DESKTOP_ID="connectDesktopId";
    private static final long CAPTURE_SERVICE_BIND_TIMEOUT_MS=10000;
    private static final int COLOR_NAVY=Color.rgb(11, 31, 58);
    private static final int COLOR_ORANGE=Color.rgb(217, 111, 22);
    private static final int COLOR_MUTED=Color.rgb(85, 113, 138);
    private static final int COLOR_LINE=Color.rgb(226, 189, 136);
    private static final int COLOR_SURFACE=Color.rgb(255, 248, 236);
    private static final int COLOR_WHITE=Color.rgb(255, 253, 248);
    private static final int COLOR_ORANGE_LIGHT=Color.rgb(246, 201, 142);
    private EditText serverInput, sessionInput;
    private TextView status;
    private Button startButton;
    private Button disconnectButton;
    private boolean captureRequestCancelled;
    private CheckBox remoteControlConsent;
    private volatile boolean allowRemoteControl;
    private LinearLayout appRoot, pageBody;
    private View tabBar;
    private HorizontalScrollView tabScroll;
    private Button tabPairing, tabShare, tabMirror, tabClipbox, tabFiles;
    private int activeFeaturePage;
    private float featureSwipeStartX, featureSwipeStartY;
    private boolean featureSwipeStartedInContent;
    private EditText pairingServerInput, pairedServerInput;
    private LinearLayout pairingCodeInput;
    private LinearLayout desktopInstallationList;
    private Button addDeviceButton;
    private final ArrayList<EditText> pairingCodeDigits=new ArrayList<>();
    private boolean updatingPairingCode;
    private boolean switchingPairingAccount;
    private TextView pairingStatus;
    private TextView homeSubtitle;
    private EditText clipRoomInput, clipTextInput, clipServerInput;
    private TextView clipStatus, clipCount, clipDeviceCount;
    private LinearLayout clipList;
    private Button clipJoinButton;
    private Button cancelFileTransferButton;
    private Button retryFileTransferButton;
    private CheckBox clipAutoCopy;
    private TextView fileStatus;
    private TextView fileHistory;
    private AndroidFileService fileService;
    private P2PFileTransferManager outgoingFileTransfers;
    private boolean directTransferBusy;
    private final ArrayDeque<Uri> pendingFileUris=new ArrayDeque<>();
    private Uri currentFileUri;
    private Uri lastFailedFileUri;
    private String fileAccessToken="";
    private String fileAccountEmail="";
    private String pairingDeviceId="";
    private String appPairingServer="";
    private String appPairingCode="";
    private boolean isPaired;
    private boolean isConnected;
    private boolean hasActiveDesktopSession;
    private boolean transferPermissionsRequested;
    private ClipboxClient clipboxClient;
    private final DevicePresenceClient devicePresenceClient=new DevicePresenceClient();
    private String clipRoom;
    private String clipDraft="";
    private String clipDeviceId;
    private String registeredPresenceUrl;
    private boolean deviceRegistered;
    private JSONArray currentClipItems=new JSONArray();
    private int currentClipDeviceCount;
    private final Set<String> seenClipIds = new HashSet<>();
    private boolean clipInitialStateReceived;
    private PeerConnectionFactory factory;
    private PeerConnection peer;
    private EglBase eglBase;
    private VideoSource videoSource;
    private VideoTrack videoTrack;
    private DataChannel dataChannel;
    private NativeWebSocketClient signalingSocket;
    private String pendingConnectionRequestId="";
    private String pendingConnectionDeviceName="";
    private String pendingConnectionDesktopId="";
    private String outgoingConnectionRequestId="";
    private String outgoingConnectionDesktopId="";
    private String activeDesktopId="";
    private String pendingNotificationRequestId="";
    private String pendingNotificationDeviceName="";
    private String pendingNotificationDesktopId="";
    private boolean activityInForeground;
    private final BroadcastReceiver pairingEventReceiver=new BroadcastReceiver(){
        @Override public void onReceive(Context context, Intent intent){
            if(PairingNotificationService.ACTION_PAIRING_REVOKED.equals(intent.getAction())){
                if(!switchingPairingAccount&&isPaired){
                    runOnUiThread(()->handlePairingRevoked("This phone was unpaired from the desktop."));
                }
                return;
            }

            if(PairingNotificationService.ACTION_CONNECT_RESPONSE.equals(intent.getAction())){
                String requestId=intent.getStringExtra(PairingNotificationService.EXTRA_REQUEST_ID);
                boolean approved=intent.getBooleanExtra(PairingNotificationService.EXTRA_APPROVED,false);
                if(intent.getBooleanExtra(PairingNotificationService.EXTRA_DISCONNECTED,false)){
                    handleDesktopSessionDisconnected();
                    return;
                }
                if(requestId!=null&&!requestId.isEmpty()) handleOutgoingConnectionResponse(requestId,approved);
                return;
            }
            if(!activityInForeground||!isPaired) return;
            String requestId=intent.getStringExtra(PairingNotificationService.EXTRA_REQUEST_ID);
            if(requestId==null||requestId.isEmpty()) return;
            String deviceName=intent.getStringExtra(PairingNotificationService.EXTRA_DEVICE_NAME);
            String desktopId=intent.getStringExtra(PairingNotificationService.EXTRA_DESKTOP_ID);
            showConnectionRequest(requestId,deviceName==null?"SyncSphere desktop":deviceName,desktopId);
        }
    };
    private final List<IceCandidate> pendingIceCandidates = new CopyOnWriteArrayList<>();
    private final Queue<IceCandidate> pendingLocalIceCandidates = new ConcurrentLinkedQueue<>();
    private volatile boolean remoteDescriptionSet;
    private volatile int sentIceCandidateCount;
    private volatile int receivedIceCandidateCount;
    private volatile int generatedIceCandidateCount;
    private volatile PeerConnection.IceConnectionState iceConnectionState =
            PeerConnection.IceConnectionState.NEW;
    private volatile PeerConnection.IceGatheringState iceGatheringState =
            PeerConnection.IceGatheringState.NEW;
    private volatile boolean localAnswerSet;
    private volatile boolean localAnswerHasIceCredentials;
    private String sessionId, deviceId;
    private MediaProjectionManager projectionManager;
    private ClipboardManager clipboard;
    private boolean suppressClipboard;
    private ScreenCaptureService captureService;
    private ScreenAudioCapture screenAudioCapture;
    private boolean captureServiceBound;
    private Intent capturePermissionData;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final Runnable desktopInstallationPoll = new Runnable() {
        @Override public void run() {
            if (!activityInForeground || !isPaired || activeFeaturePage != 0
                    || desktopInstallationList == null) return;
            refreshDesktopInstallations();
            mainHandler.postDelayed(this, 5000);
        }
    };
    private final Runnable captureServiceBindTimeout = () -> {
        if (captureServiceBound || capturePermissionData == null) return;
        capturePermissionData = null;
        status.setText("Screen capture service did not connect. Close and reopen SyncSphere, then try again.");
        stopService(new Intent(this,ScreenCaptureService.class));
        tearDownWebRTC();
    };

    private final ServiceConnection captureServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName name, IBinder service) {
            mainHandler.removeCallbacks(captureServiceBindTimeout);
            ScreenCaptureService.LocalBinder binder = (ScreenCaptureService.LocalBinder) service;
            captureService = binder.getService();
            captureServiceBound = true;
            if (capturePermissionData != null) {
                status.setText("Capture service ready. Preparing video…");
                Intent permissionData = capturePermissionData;
                capturePermissionData = null;
                continueScreenCapture(permissionData);
            }
        }

        @Override
        public void onServiceDisconnected(ComponentName name) {
            mainHandler.removeCallbacks(captureServiceBindTimeout);
            captureService = null;
            captureServiceBound = false;
            if (status != null) status.setText("Screen capture service disconnected.");
        }
    };

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        android.content.SharedPreferences preferences=getSharedPreferences("syncsphere",MODE_PRIVATE);
        android.content.SharedPreferences appPreferences=getPreferences(MODE_PRIVATE);
        deviceId=preferences.getString("deviceId",UUID.randomUUID().toString());
        clipDeviceId=deviceId;
        pairingDeviceId=stored(appPreferences,preferences,"pairingDeviceId","");
        fileAccessToken=stored(appPreferences,preferences,"fileAccessToken","");
        fileAccountEmail=stored(appPreferences,preferences,"fileAccountEmail","");
        appPairingCode=stored(appPreferences,preferences,"appPairingCode","");
        outgoingConnectionDesktopId=stored(appPreferences,preferences,"outgoingConnectionDesktopId","");
        String configuredWebSocketUrl=configuredServerUrl();
        appPairingServer=configuredWebSocketUrl==null
                ?stored(appPreferences,preferences,"appPairingServer",serverUrl())
                :configuredWebSocketUrl;
        outgoingConnectionRequestId=stored(appPreferences,preferences,"outgoingConnectionRequestId","");
        appPreferences.edit().remove("accountAccessToken").apply();
        String normalizedPairingServer=normalizeWebSocketUrl(appPairingServer);
        if(normalizedPairingServer==null){
            appPairingServer="";
            // Keep credentials until the backend confirms that this device was unpaired.
            // A temporarily unavailable or malformed URL must not destroy a valid pairing.
        }else{
            appPairingServer=normalizedPairingServer;
        }
        // Keep the pairing, but require a fresh desktop approval for each app start.
        isPaired=!pairingDeviceId.isEmpty()&&!fileAccessToken.isEmpty()&&!appPairingCode.isEmpty();
        // Pairing now unlocks the first session without a separate Connect approval.
        isConnected=isPaired;
        hasActiveDesktopSession=false;
        fileService=new AndroidFileService();
        preferences.edit().putString("deviceId",deviceId).putString("clipDeviceId",clipDeviceId).apply();
        buildUi();
        IntentFilter pairingEvents=new IntentFilter();
        pairingEvents.addAction(PairingNotificationService.ACTION_CONNECT_REQUEST);
        pairingEvents.addAction(PairingNotificationService.ACTION_CONNECT_RESPONSE);
        pairingEvents.addAction(PairingNotificationService.ACTION_PAIRING_REVOKED);
        if(Build.VERSION.SDK_INT>=33){
            registerReceiver(pairingEventReceiver,pairingEvents,Context.RECEIVER_NOT_EXPORTED);
        }else{
            registerReceiver(pairingEventReceiver,pairingEvents);
        }
        String launchRequestId=getIntent().getStringExtra(EXTRA_CONNECT_REQUEST_ID);
        if(launchRequestId!=null&&!launchRequestId.isEmpty()&&isPaired){
            String launchDeviceName=getIntent().getStringExtra(EXTRA_CONNECT_DEVICE_NAME);
            String launchDesktopId=getIntent().getStringExtra(EXTRA_CONNECT_DESKTOP_ID);
            mainHandler.post(()->showConnectionRequest(launchRequestId,
                    launchDeviceName==null?"SyncSphere desktop":launchDeviceName,launchDesktopId));
        }
    }

    @Override protected void onResume() {
        super.onResume();
        activityInForeground=true;
        if (isPaired) {
            startPairingMonitor();
            verifyStoredPairing();
            if (activeFeaturePage == 0) mainHandler.post(desktopInstallationPoll);
            checkOutgoingConnection();
            if(!transferPermissionsRequested){
                transferPermissionsRequested=true;
                requestTransferPermissions();
            }
        }
    }

    @Override public boolean dispatchTouchEvent(MotionEvent event) {
        int action=event.getActionMasked();
        if(action==MotionEvent.ACTION_DOWN){
            featureSwipeStartX=event.getRawX();
            featureSwipeStartY=event.getRawY();
            featureSwipeStartedInContent=isPaired&&isConnected&&tabBar!=null&&pageBody!=null
                    &&isBelowFeatureTabs(featureSwipeStartY)
                    &&!isTouchOnTextInput(pageBody,featureSwipeStartX,featureSwipeStartY);
        }

        boolean handled=super.dispatchTouchEvent(event);
        if(action==MotionEvent.ACTION_UP&&featureSwipeStartedInContent){
            float deltaX=event.getRawX()-featureSwipeStartX;
            float deltaY=event.getRawY()-featureSwipeStartY;
            featureSwipeStartedInContent=false;
            if(Math.abs(deltaX)>=dp(72)&&Math.abs(deltaX)>Math.abs(deltaY)*1.25f){
                showAdjacentFeature(deltaX<0?1:-1);
            }
        }else if(action==MotionEvent.ACTION_CANCEL){
            featureSwipeStartedInContent=false;
        }
        return handled;
    }

    private boolean isBelowFeatureTabs(float rawY){
        int[] location=new int[2];
        tabBar.getLocationOnScreen(location);
        return rawY>=location[1]+tabBar.getHeight();
    }

    private boolean isTouchOnTextInput(View view,float rawX,float rawY){
        if(view.getVisibility()!=View.VISIBLE) return false;
        int[] location=new int[2];
        view.getLocationOnScreen(location);
        if(rawX<location[0]||rawX>=location[0]+view.getWidth()
                ||rawY<location[1]||rawY>=location[1]+view.getHeight()) return false;
        if(view instanceof EditText) return true;
        if(view instanceof ViewGroup){
            ViewGroup group=(ViewGroup)view;
            for(int index=group.getChildCount()-1;index>=0;index--){
                if(isTouchOnTextInput(group.getChildAt(index),rawX,rawY)) return true;
            }
        }
        return false;
    }

    @Override protected void onPause() {
        activityInForeground=false;
        mainHandler.removeCallbacks(desktopInstallationPoll);
        super.onPause();
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        String requestId=intent.getStringExtra(EXTRA_CONNECT_REQUEST_ID);
        if(requestId!=null&&!requestId.isEmpty()&&isPaired){
            String deviceName=intent.getStringExtra(EXTRA_CONNECT_DEVICE_NAME);
            String desktopId=intent.getStringExtra(EXTRA_CONNECT_DESKTOP_ID);
            showConnectionRequest(requestId,deviceName==null?"SyncSphere desktop":deviceName,desktopId);
        }
    }

    @Override public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        super.onRequestPermissionsResult(requestCode,permissions,grantResults);
        if(requestCode==NOTIFICATION_PERMISSION_REQUEST&&!pendingNotificationRequestId.isEmpty()){
            String requestId=pendingNotificationRequestId;
            String deviceName=pendingNotificationDeviceName;
            String desktopId=pendingNotificationDesktopId;
            pendingNotificationRequestId="";
            pendingNotificationDeviceName="";
            pendingNotificationDesktopId="";
            if(grantResults.length>0&&grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED){
                postConnectionNotification(requestId,deviceName,desktopId);
            }
        }
        if(requestCode==TRANSFER_NOTIFICATION_PERMISSION_REQUEST){
            if(grantResults.length>0&&grantResults[0]==android.content.pm.PackageManager.PERMISSION_GRANTED){
                requestLegacyStoragePermission();
            }
        }
    }

    private void buildUi(){
        appRoot=new LinearLayout(this);
        appRoot.setOrientation(LinearLayout.VERTICAL);
        appRoot.setBackgroundColor(COLOR_SURFACE);

        LinearLayout header=new LinearLayout(this);
        header.setGravity(Gravity.CENTER_VERTICAL);
        header.setPadding(dp(22),dp(18),dp(22),dp(14));
        header.setBackgroundColor(COLOR_WHITE);
        TextView brand=new TextView(this);
        brand.setText("SyncSphere");
        brand.setTextColor(COLOR_NAVY);
        brand.setTextSize(22);
        brand.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        header.addView(brand,new LinearLayout.LayoutParams(0,dp(34),1));
        TextView badge=new TextView(this);
        badge.setText("CROSS-DEVICE");
        badge.setTextColor(COLOR_NAVY);
        badge.setTextSize(10);
        badge.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        badge.setPadding(dp(10),dp(7),dp(10),dp(7));
        badge.setBackground(roundRect(COLOR_ORANGE_LIGHT,dp(20)));
        header.addView(badge);
        appRoot.addView(header);

        tabScroll=new HorizontalScrollView(this);
        tabScroll.setHorizontalScrollBarEnabled(false);
        tabScroll.setFillViewport(true);
        LinearLayout tabs=new LinearLayout(this);
        tabs.setGravity(Gravity.CENTER_VERTICAL);
        tabs.setPadding(dp(4),dp(6),dp(4),dp(6));
        tabs.setBackgroundColor(COLOR_WHITE);
        tabPairing=makeTab(isPaired?"Home":"Pair");
        tabShare=makeTab("Remote");
        tabMirror=makeTab("Mirror");
        tabClipbox=makeTab("Clipbox");
        tabFiles=makeTab("Files");
        tabs.addView(tabPairing,tabParams());
        tabs.addView(tabShare,tabParams());
        tabs.addView(tabMirror,tabParams());
        tabs.addView(tabClipbox,tabParams());
        tabs.addView(tabFiles,tabParams());
        tabScroll.addView(tabs,new HorizontalScrollView.LayoutParams(-1,-1));
        tabBar=tabScroll;

        ScrollView scroll=new ScrollView(this);
        scroll.setFillViewport(true);
        pageBody=new LinearLayout(this);
        pageBody.setOrientation(LinearLayout.VERTICAL);
        pageBody.setPadding(dp(18),dp(20),dp(18),dp(26));
        pageBody.setClipToPadding(false);
        scroll.setBackgroundColor(COLOR_SURFACE);
        scroll.addView(pageBody);
        appRoot.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        appRoot.addView(tabBar,new LinearLayout.LayoutParams(-1,dp(66)));
        setContentView(appRoot);
        tabPairing.setOnClickListener(v->showPairing());
        tabShare.setOnClickListener(v->showScreenShare());
        tabMirror.setOnClickListener(v->showScreenMirroring());
        tabClipbox.setOnClickListener(v->showClipbox());
        tabFiles.setOnClickListener(v->showFiles());
        tabBar.setVisibility(View.VISIBLE);
        setFeatureTabsVisible(isConnected);
        showPairing();

        clipboard=(ClipboardManager)getSystemService(CLIPBOARD_SERVICE);
        clipboard.addPrimaryClipChangedListener(()->{
            if(suppressClipboard || dataChannel==null || dataChannel.state()!=DataChannel.State.OPEN) return;
            try { String text=clipboard.getPrimaryClip().getItemAt(0).coerceToText(this).toString(); sendData(new JSONObject().put("type","CLIPBOARD").put("text",text)); } catch(Exception ignored){}
        });
    }

    private void showScreenShare(){
        if(!isPaired){showPairing();return;}
        selectFeatureTab(1);
        pageBody.removeAllViews();
        buildScreenShareUi(pageBody,true);
    }

    private void showScreenMirroring(){
        if(!isPaired){showPairing();return;}
        selectFeatureTab(2);
        pageBody.removeAllViews();
        buildScreenShareUi(pageBody,false);
    }

    private void showClipbox(){
        if(!isPaired){showPairing();return;}
        selectFeatureTab(3);
        pageBody.removeAllViews();
        buildClipboxUi(pageBody);
    }

    private void showFiles(){
        if(!isPaired){showPairing();return;}
        selectFeatureTab(4);
        pageBody.removeAllViews();
        buildFilesUi(pageBody);
    }

    private void selectFeatureTab(int page){
        activeFeaturePage=page;
        mainHandler.removeCallbacks(desktopInstallationPoll);
        if(page==0&&isPaired&&activityInForeground) mainHandler.post(desktopInstallationPoll);
        styleTab(tabPairing,page==0);
        styleTab(tabShare,page==1);
        styleTab(tabMirror,page==2);
        styleTab(tabClipbox,page==3);
        styleTab(tabFiles,page==4);
        Button selected=page==0?tabPairing:page==1?tabShare:page==2?tabMirror:page==3?tabClipbox:tabFiles;
        if(tabScroll!=null){
            tabScroll.post(()->{
                if(activeFeaturePage!=page) return;
                int target=page==0?0:selected.getLeft()-(tabScroll.getWidth()-selected.getWidth())/2;
                tabScroll.smoothScrollTo(Math.max(0,target),0);
            });
        }
    }

    private void showAdjacentFeature(int direction){
        int nextPage=activeFeaturePage+direction;
        if(nextPage<0||nextPage>4||!isPaired||!isConnected) return;
        switch(nextPage){
            case 0: showPairing(); break;
            case 1: showScreenShare(); break;
            case 2: showScreenMirroring(); break;
            case 3: showClipbox(); break;
            case 4: showFiles(); break;
            default: return;
        }
        pageBody.setTranslationX(direction>0?dp(18):-dp(18));
        pageBody.setAlpha(0.82f);
        pageBody.animate().translationX(0).alpha(1f).setDuration(160).start();
    }

    private void setFeatureTabsVisible(boolean visible){
        int visibility=visible&&isPaired?View.VISIBLE:View.GONE;
        tabShare.setVisibility(visibility);
        tabMirror.setVisibility(visibility);
        tabClipbox.setVisibility(visibility);
        tabFiles.setVisibility(visibility);
    }

    private void showPairing(){
        selectFeatureTab(0);
        if(tabPairing!=null) tabPairing.setText(isPaired?"Home":"Pair");
        pageBody.removeAllViews();
        if(isPaired){
            pageBody.addView(heading("Home"));
            homeSubtitle=subtitle(homeDescription());
            pageBody.addView(homeSubtitle,bottomMargin(18));
            addQuickSharePermissionNotice(pageBody);
            pairedServerInput=editText("wss://your-domain.com/ws",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
            pairedServerInput.setText(appPairingServer);
            LinearLayout card=card(pageBody);
            card.addView(subtitle("Connect from this phone sends a request to the desktop for approval."),bottomMargin(12));
            pairingStatus=subtitle("Verifying pairing…");
            card.addView(fieldLabel("Connection status"));
            if(!isConnected) pairingStatus.setText(!outgoingConnectionRequestId.isEmpty()
                    ?"Connection request sent. Waiting for desktop approval."
                    :!pendingConnectionRequestId.isEmpty()
                    ?"Desktop connection request received. Tap Connect to approve."
                    :"Paired. Ready to connect.");
            pairingStatus.setPadding(dp(14),dp(12),dp(14),dp(12));
            pairingStatus.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
            card.addView(pairingStatus,bottomMargin(14));
            card.addView(subtitle("If the desktop's local IP changed, scan its current pairing QR to update this phone."),bottomMargin(10));
            card.addView(fieldLabel("Desktop installations"));
            desktopInstallationList=new LinearLayout(this);
            desktopInstallationList.setOrientation(LinearLayout.VERTICAL);
            card.addView(desktopInstallationList,bottomMargin(14));
            addDeviceButton=secondaryButton("Pair a new device");
            card.addView(addDeviceButton,new LinearLayout.LayoutParams(-1,dp(48)));
            addDeviceButton.setOnClickListener(v->launchQrScanner());
            Button unpair=secondaryButton("Disconnect and unpair");
            LinearLayout.LayoutParams unpairParams=new LinearLayout.LayoutParams(-1,dp(52));
            unpairParams.topMargin=dp(10);
            card.addView(unpair,unpairParams);
            unpair.setOnClickListener(v->confirmUnpair());
            String pairingServer=normalizeWebSocketUrl(appPairingServer);
            if(pairingServer==null){
                pairingStatus.setText("Desktop server address is missing. Scan the desktop QR to pair again.");
                return;
            }
            fileService.validatePairing(pairingServer,fileAccessToken,new AndroidFileService.ResultCallback(){
                @Override public void onSuccess(String response){
                    runOnUiThread(()->{
                        refreshDesktopInstallations();
                        if(pairingStatus!=null) pairingStatus.setText(isConnected
                                ?"Connection is active."
                                :!outgoingConnectionRequestId.isEmpty()
                                ?"Connection request sent. Waiting for desktop approval."
                                :!pendingConnectionRequestId.isEmpty()
                                ?pendingConnectionDeviceName+" is requesting a connection. Connect to approve."
                                :"Paired. Ready to connect.");
                    });
                }
                @Override public void onError(String error){
                    runOnUiThread(()->{
                        if(pairingStatus!=null) pairingStatus.setText("Could not verify pairing: "+error);
                    });
                }
                @Override public void onUnauthorized(String error){
                    runOnUiThread(()->handlePairingRevoked(error));
                }
            });
            return;
        }
        pageBody.addView(heading("Pair device"));
        pageBody.addView(subtitle("Connect this Android phone to your SyncSphere desktop. Scan the desktop QR or enter its one-time code to continue."),bottomMargin(18));
        LinearLayout card=card(pageBody);
        card.addView(fieldLabel("Desktop server URL"));
        pairingServerInput=editText("ws://desktop-ip:8080/ws",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        String configuredUrl=configuredServerUrl();
        pairingServerInput.setText(configuredUrl==null?"":configuredUrl);
        card.addView(pairingServerInput,bottomMargin(12));
        pairingStatus=subtitle("Waiting to pair");
        card.addView(fieldLabel("Pairing status"));
        pairingStatus.setPadding(dp(14),dp(12),dp(14),dp(12));
        pairingStatus.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
        card.addView(pairingStatus,bottomMargin(16));
        Button scan=primaryButton("Scan desktop QR code");
        card.addView(scan,new LinearLayout.LayoutParams(-1,dp(52)));
        scan.setOnClickListener(v->launchQrScanner());
        TextView or=subtitle("Or enter the one-time code shown on desktop");
        or.setPadding(0,dp(16),0,dp(8));
        card.addView(or);
        card.addView(fieldLabel("Desktop pairing code"));
        pairingCodeInput=buildPairingCodeInput();
        card.addView(pairingCodeInput,bottomMargin(16));
        Button submit=secondaryButton("Connect with code");
        card.addView(submit,new LinearLayout.LayoutParams(-1,dp(52)));
        submit.setOnClickListener(v->claimWithOtp());
    }

    private void refreshDesktopInstallations(){
        if(desktopInstallationList==null||!isPaired||fileService==null||fileAccessToken.isEmpty()) return;
        fileService.getDesktopInstallations(appPairingServer,fileAccessToken,new AndroidFileService.ResultCallback(){
            @Override public void onSuccess(String response){
                try{
                    JSONArray desktops=new JSONArray(response);
                    runOnUiThread(()->renderDesktopInstallations(desktops));
                }catch(Exception error){
                    runOnUiThread(()->{
                        if(desktopInstallationList!=null){
                            desktopInstallationList.removeAllViews();
                            desktopInstallationList.addView(subtitle("Could not read desktop installations."));
                        }
                    });
                }
            }
            @Override public void onError(String error){
                runOnUiThread(()->{
                    if(desktopInstallationList!=null&&desktopInstallationList.getChildCount()==0){
                        desktopInstallationList.addView(subtitle("Could not load desktop installations: "+error));
                    }
                });
            }
            @Override public void onUnauthorized(String error){
                runOnUiThread(()->handlePairingRevoked(error));
            }
        });
    }

    private void renderDesktopInstallations(JSONArray desktops){
        if(desktopInstallationList==null) return;
        desktopInstallationList.removeAllViews();
        boolean activeSessionFound=false;
        if(desktops.length()==0){
            hasActiveDesktopSession=false;
            activeDesktopId="";
            if(homeSubtitle!=null) homeSubtitle.setText(homeDescription());
            desktopInstallationList.addView(subtitle(
                    "No desktop installations have checked in yet. Open SyncSphere on each desktop using this account."));
            return;
        }
        activeDesktopId="";
        for(int index=0;index<desktops.length();index++){
            JSONObject desktop=desktops.optJSONObject(index);
            if(desktop==null) continue;
            String desktopId=desktop.optString("desktopId","");
            boolean online=desktop.optBoolean("online",false);
            boolean connected=desktop.optBoolean("connected",false);
            activeSessionFound=activeSessionFound||connected;
            if(connected&&activeDesktopId.isEmpty()) activeDesktopId=desktopId;
            boolean waitingForApproval=!connected && desktopId.equals(outgoingConnectionDesktopId)
                    &&!outgoingConnectionRequestId.isEmpty();
            boolean incomingRequest=desktopId.equals(pendingConnectionDesktopId)
                    &&!pendingConnectionRequestId.isEmpty();
            LinearLayout row=new LinearLayout(this);
            row.setOrientation(LinearLayout.VERTICAL);
            row.setPadding(dp(14),dp(14),dp(14),dp(14));
            row.setBackground(roundRect(COLOR_WHITE,dp(12),COLOR_LINE));
            LinearLayout summary=new LinearLayout(this);
            summary.setGravity(Gravity.CENTER_VERTICAL);
            LinearLayout details=new LinearLayout(this);
            details.setOrientation(LinearLayout.VERTICAL);
            TextView name=subtitle(desktop.optString("deviceName","SyncSphere desktop"));
            name.setTextColor(COLOR_NAVY);
            name.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
            details.addView(name);
            String activeDeviceName=desktop.optString("activeDeviceName","");
            details.addView(subtitle(connected&&!activeDeviceName.isEmpty()
                    ?"Active session with "+activeDeviceName
                    :online?"This desktop is paired to your account":"Desktop app is offline"));
            summary.addView(details,new LinearLayout.LayoutParams(0,-2,1));
            TextView state=subtitle(connected?"Connected":online?"Paired · Not connected":"Paired · Offline");
            state.setTextColor(connected?Color.rgb(35,120,72):COLOR_MUTED);
            state.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
            state.setPadding(dp(9),dp(7),dp(9),dp(7));
            state.setGravity(Gravity.CENTER);
            state.setBackground(roundRect(connected?Color.rgb(226,245,232):COLOR_SURFACE,dp(16)));
            summary.addView(state,new LinearLayout.LayoutParams(-2,-2));
            row.addView(summary,new LinearLayout.LayoutParams(-1,-2));
            Button connect=primaryButton(connected?"Connected":incomingRequest?"Approve"
                    :waitingForApproval?"Waiting…":"Connect");
            connect.setEnabled(!connected && incomingRequest
                    ||(!connected&&online&&outgoingConnectionRequestId.isEmpty()));
            connect.setOnClickListener(v->{
                if(incomingRequest){
                    connect.setEnabled(false);
                    connect.setText("Approving…");
                    respondToConnection(pendingConnectionRequestId,true);
                }else if(!outgoingConnectionRequestId.isEmpty()){
                    return;
                }else{
                    connect.setEnabled(false);
                    connect.setText("Requesting…");
                    requestDesktopConnection(connect,pairingStatus,desktopId);
                }
            });
            LinearLayout actions=new LinearLayout(this);
            actions.setGravity(Gravity.END);
            LinearLayout.LayoutParams actionsParams=new LinearLayout.LayoutParams(-1,dp(44));
            actionsParams.topMargin=dp(12);
            if(connected){
                Button disconnect=secondaryButton("Disconnect");
                actions.addView(disconnect,new LinearLayout.LayoutParams(-1,dp(44)));
                disconnect.setOnClickListener(v->disconnectDesktopInstallation(disconnect,pairingStatus,desktopId));
            }else{
                actions.addView(connect,new LinearLayout.LayoutParams(-1,dp(44)));
            }
            row.addView(actions,actionsParams);
            LinearLayout.LayoutParams rowParams=new LinearLayout.LayoutParams(-1,-2);
            rowParams.bottomMargin=dp(8);
            desktopInstallationList.addView(row,rowParams);
        }
        hasActiveDesktopSession=activeSessionFound;
        if(homeSubtitle!=null) homeSubtitle.setText(homeDescription());
    }

    private String homeDescription(){
        return hasActiveDesktopSession
                ?"Your phone is connected to "+fileAccountEmail+". Choose a feature below to get started."
                :"Your paired desktop devices and SyncSphere features are shown below.";
    }

    private void disconnectDesktopInstallation(Button disconnectButton, TextView requestStatus,
            String desktopId){
        if(fileService==null||fileAccessToken.isEmpty()||desktopId.isEmpty()) return;
        disconnectButton.setEnabled(false);
        disconnectButton.setText("Disconnecting…");
        fileService.disconnectDesktopInstallation(appPairingServer,fileAccessToken,desktopId,
                new AndroidFileService.ResultCallback(){
                    @Override public void onSuccess(String response){
                        outgoingConnectionRequestId="";
                        outgoingConnectionDesktopId="";
                        activeDesktopId="";
                        getPreferences(MODE_PRIVATE).edit()
                                .remove("outgoingConnectionRequestId")
                                .remove("outgoingConnectionDesktopId").apply();
                        runOnUiThread(()->{
                            isConnected=false;
                            hasActiveDesktopSession=false;
                            setFeatureTabsVisible(false);
                            if(requestStatus!=null) requestStatus.setText("Disconnected from the desktop.");
                            showPairing();
                        });
                    }
                    @Override public void onError(String error){
                        runOnUiThread(()->{
                            disconnectButton.setEnabled(true);
                            disconnectButton.setText("Disconnect");
                            if(requestStatus!=null) requestStatus.setText("Could not disconnect: "+error);
                        });
                    }
                    @Override public void onUnauthorized(String error){
                        runOnUiThread(()->handlePairingRevoked(error));
                    }
                });
    }

    private void claimWithOtp(){
        StringBuilder code=new StringBuilder();
        for(EditText digit:pairingCodeDigits) code.append(digit.getText().toString());
        String otp=code.toString().trim();
        if(!otp.matches("[0-9]{8}")){
            if(!pairingCodeDigits.isEmpty()){
                pairingCodeDigits.get(0).setError("Enter the 8-digit one-time code");
                pairingCodeDigits.get(0).requestFocus();
            }
            return;
        }
        claimPairing(pairingServerInput.getText().toString(),null,null,otp);
    }

    private LinearLayout buildPairingCodeInput(){
        pairingCodeDigits.clear();
        LinearLayout row=new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setGravity(Gravity.CENTER);
        for(int index=0;index<8;index++){
            final int digitIndex=index;
            EditText digit=new EditText(this);
            digit.setSingleLine(true);
            digit.setInputType(InputType.TYPE_CLASS_NUMBER);
            digit.setImeOptions(index==7?android.view.inputmethod.EditorInfo.IME_ACTION_DONE
                    :android.view.inputmethod.EditorInfo.IME_ACTION_NEXT);
            digit.setTextSize(20);
            digit.setTextColor(COLOR_NAVY);
            digit.setGravity(Gravity.CENTER);
            digit.setPadding(0,0,0,0);
            digit.setSelectAllOnFocus(true);
            digit.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
            digit.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(8)});
            digit.setOnFocusChangeListener((view,hasFocus)->
                    digit.setBackground(roundRect(hasFocus?COLOR_ORANGE_LIGHT:COLOR_SURFACE,
                            dp(12),hasFocus?COLOR_ORANGE:COLOR_LINE)));
            digit.addTextChangedListener(new TextWatcher(){
                @Override public void beforeTextChanged(CharSequence text,int start,int count,int after){}
                @Override public void onTextChanged(CharSequence text,int start,int before,int count){}
                @Override public void afterTextChanged(Editable value){
                    if(updatingPairingCode) return;
                    String digits=value.toString().replaceAll("[^0-9]","");
                    if(digits.length()<=1){
                        if(digits.length()==1&&digitIndex<pairingCodeDigits.size()-1){
                            pairingCodeDigits.get(digitIndex+1).requestFocus();
                        }
                        return;
                    }
                    updatingPairingCode=true;
                    try{
                        for(int position=digitIndex;position<pairingCodeDigits.size();position++){
                            int source=position-digitIndex;
                            pairingCodeDigits.get(position).setText(source<digits.length()
                                    ?String.valueOf(digits.charAt(source)):"");
                        }
                    }finally{
                        updatingPairingCode=false;
                    }
                    int next=Math.min(digitIndex+digits.length(),pairingCodeDigits.size()-1);
                    pairingCodeDigits.get(next).requestFocus();
                    pairingCodeDigits.get(next).setSelection(pairingCodeDigits.get(next).length());
                }
            });
            digit.setOnKeyListener((view,keyCode,event)->{
                if(keyCode==KeyEvent.KEYCODE_DEL&&event.getAction()==KeyEvent.ACTION_DOWN
                        &&digit.length()==0&&digitIndex>0){
                    EditText previous=pairingCodeDigits.get(digitIndex-1);
                    previous.requestFocus();
                    previous.setSelection(previous.length());
                    return true;
                }
                return false;
            });
            pairingCodeDigits.add(digit);
            LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(54),1);
            if(index>0) params.leftMargin=dp(6);
            row.addView(digit,params);
        }
        return row;
    }

    private void claimPairing(String server,String pairId,String secret,String otp){
        String websocketUrl=normalizeWebSocketUrl(server);
        if(websocketUrl==null){
            if(pairingStatus!=null) pairingStatus.setText("Enter a valid ws:// or wss:// backend URL.");
            return;
        }
        boolean wasPaired=isPaired;
        String currentAccount=fileAccountEmail;
        try{
            JSONObject request=new JSONObject()
                    .put("deviceId",deviceId)
                    .put("deviceName",android.os.Build.MODEL);
            if(pairId!=null&&secret!=null) request.put("pairId",pairId).put("secret",secret);
            else request.put("otp",otp);
            if(pairingStatus!=null) pairingStatus.setText("Pairing with desktop…");
            fileService.claimPairing(websocketUrl,request,new AndroidFileService.ResultCallback(){
                @Override public void onSuccess(String response){
                    try{
                        JSONObject result=new JSONObject(response);
                        String token=result.getString("token");
                        String pairedId=result.getString("deviceId");
                        String owner=result.getString("ownerEmail");
                        String room=result.getString("pairingCode");
                        String connectedDesktopId=result.getString("desktopId");
                        boolean sameAccount=wasPaired&&owner.equals(currentAccount);
                        if(token.isEmpty()||pairedId.isEmpty()||connectedDesktopId.isEmpty()
                                ||!room.matches("[A-Z0-9]{12}")){
                            throw new IllegalStateException("The pairing response is incomplete.");
                        }
                        getPreferences(MODE_PRIVATE).edit()
                                .putString("pairingDeviceId",pairedId)
                                .putString("fileAccessToken",token)
                                .putString("fileAccountEmail",owner)
                                .putString("appPairingServer",websocketUrl)
                                .putString("appPairingCode",room)
                                .putString("clipRoom",room)
                                .putString("serverUrl",websocketUrl)
                                .apply();
                        pairingDeviceId=pairedId;
                        fileAccessToken=token;
                        fileAccountEmail=owner;
                        appPairingServer=websocketUrl;
                        appPairingCode=room;
                        clipRoom=room;
                        isPaired=true;
                        activeDesktopId=connectedDesktopId;
                        hasActiveDesktopSession=true;
                        isConnected=true;
                        switchingPairingAccount=false;
                        runOnUiThread(()->{
                            transferPermissionsRequested=true;
                            requestTransferPermissions();
                            setFeatureTabsVisible(isConnected);
                            startPairingMonitor();
                            verifyStoredPairing();
                            showPairing();
                        });
                    }catch(Exception error){
                        runOnUiThread(()->{
                            if(pairingStatus!=null) pairingStatus.setText("Could not read the pairing response: "+error.getMessage());
                        });
                    }
                }
                @Override public void onError(String error){
                    runOnUiThread(()->{
                        switchingPairingAccount=false;
                        if(pairingStatus!=null) pairingStatus.setText("Pairing failed: "+error);
                    });
                }
                @Override public void onConflict(String error){
                    runOnUiThread(()->{
                        switchingPairingAccount=false;
                        if(wasPaired){
                            confirmPairingAccountSwitch(websocketUrl,pairId,secret);
                        }else if(pairingStatus!=null){
                            pairingStatus.setText("Pairing failed: "+error);
                        }
                    });
                }
            });
        }catch(Exception error){
            if(pairingStatus!=null) pairingStatus.setText("Could not prepare pairing request: "+error.getMessage());
        }
    }

    private void confirmPairingAccountSwitch(String server,String pairId,String secret){
        new AlertDialog.Builder(this).setTitle("Switch desktop account?")
                .setMessage("This phone is paired with "+fileAccountEmail
                        +". Unpair it from that account and pair it with the account that created the scanned QR?")
                .setNegativeButton("Cancel",(dialog,which)->{
                    if(pairingStatus!=null) pairingStatus.setText("Account switch cancelled.");
                })
                .setPositiveButton("Unpair and continue",(dialog,which)->{
                    switchingPairingAccount=true;
                    stopPairingMonitor();
                    fileService.unpair(server,fileAccessToken,pairingDeviceId,
                            new AndroidFileService.ResultCallback(){
                                @Override public void onSuccess(String response){
                                    runOnUiThread(()->{
                                        clearLocalPairing();
                                        showPairing();
                                        claimPairing(server,pairId,secret,null);
                                    });
                                }
                                @Override public void onError(String error){
                                    runOnUiThread(()->showAccountSwitchError(error));
                                }
                                @Override public void onUnauthorized(String error){
                                    runOnUiThread(()->showAccountSwitchError(error));
                                }
                            });
                }).show();
    }

    private void showAccountSwitchError(String error){
        switchingPairingAccount=false;
        startPairingMonitor();
        if(pairingStatus!=null) pairingStatus.setText("Could not unpair the current account: "+error);
    }

    private void confirmUnpair(){
        String server=normalizeWebSocketUrl(pairedServerInput==null?appPairingServer:pairedServerInput.getText().toString());
        if(server==null){
            new AlertDialog.Builder(this).setTitle("Could not unpair")
                    .setMessage("Enter a valid ws:// or wss:// backend URL before unpairing.")
                    .setPositiveButton("OK",null).show();
            return;
        }
        appPairingServer=server;
        new AlertDialog.Builder(this).setTitle("Unpair this phone?")
                .setMessage("Remote Access, Clipbox, and Files will stop working until you pair again.")
                .setNegativeButton("Cancel",null)
                .setPositiveButton("Unpair",(dialog,which)->{
                    fileService.unpair(server,fileAccessToken,pairingDeviceId,new AndroidFileService.ResultCallback(){
                        @Override public void onSuccess(String response){
                            runOnUiThread(()->{
                                clearLocalPairing();
                                showPairing();
                            });
                        }
                        @Override public void onError(String error){
                            runOnUiThread(()->new AlertDialog.Builder(MainActivity.this)
                                    .setTitle("Could not unpair").setMessage(error).setPositiveButton("OK",null).show());
                        }
                    });
                }).show();
    }

    private void clearLocalPairing(){
        clearConnectionNotification();
        pendingNotificationRequestId="";
        pendingNotificationDeviceName="";
        pendingNotificationDesktopId="";
        stopPairingMonitor();
        if(deviceRegistered) updateDevicePresence(false);
        if(clipboxClient!=null){clipboxClient.close();clipboxClient=null;}
        if(outgoingFileTransfers!=null){outgoingFileTransfers.close();outgoingFileTransfers=null;}
        directTransferBusy=false;
        tearDownWebRTC();
        getPreferences(MODE_PRIVATE).edit().remove("pairingDeviceId")
                .remove("fileAccessToken").remove("fileAccountEmail")
                .remove("appPairingCode").remove("clipRoom")
                .remove("outgoingConnectionRequestId")
                .remove("outgoingConnectionDesktopId").apply();
        pairingDeviceId="";
        fileAccessToken="";
        fileAccountEmail="";
        appPairingCode="";
        clipRoom=null;
        pendingConnectionRequestId="";
        pendingConnectionDeviceName="";
        pendingConnectionDesktopId="";
        outgoingConnectionRequestId="";
        outgoingConnectionDesktopId="";
        activeDesktopId="";
        isPaired=false;
        isConnected=false;
        hasActiveDesktopSession=false;
        setFeatureTabsVisible(false);
        if(desktopInstallationList!=null) desktopInstallationList.removeAllViews();
    }

    private void notifyConnectionRequest(String requestId, String deviceName, String desktopId){
        createConnectionNotificationChannel();
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            pendingNotificationRequestId=requestId;
            pendingNotificationDeviceName=deviceName;
            pendingNotificationDesktopId=desktopId;
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    NOTIFICATION_PERMISSION_REQUEST);
            return;
        }
        postConnectionNotification(requestId,deviceName,desktopId);
    }

    private void requestTransferPermissions(){
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            if(prefs.getBoolean("quickShareNotificationPermissionAsked",false)) return;
            prefs.edit().putBoolean("quickShareNotificationPermissionAsked",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                    TRANSFER_NOTIFICATION_PERMISSION_REQUEST);
            return;
        }
        requestLegacyStoragePermission();
    }

    private void requestLegacyStoragePermission(){
        if(Build.VERSION.SDK_INT<=28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            if(prefs.getBoolean("quickShareStoragePermissionAsked",false)) return;
            prefs.edit().putBoolean("quickShareStoragePermissionAsked",true).apply();
            requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                    STORAGE_PERMISSION_REQUEST);
        }
    }

    private boolean quickSharePermissionsEnabled(){
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        if(Build.VERSION.SDK_INT<=28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED) return false;
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager==null||!manager.areNotificationsEnabled()) return false;
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.O){
            NotificationChannel channel=manager.getNotificationChannel(QUICK_SHARE_NOTIFICATION_CHANNEL);
            return channel==null||channel.getImportance()!=NotificationManager.IMPORTANCE_NONE;
        }
        return true;
    }

    private void addQuickSharePermissionNotice(LinearLayout parent){
        if(quickSharePermissionsEnabled()) return;
        LinearLayout notice=card(parent);
        notice.addView(subtitle("Allow SyncSphere notifications (and storage access on Android 9 and older) for direct file-transfer alerts."),
                bottomMargin(8));
        Button enable=secondaryButton("Enable transfer notifications");
        notice.addView(enable,new LinearLayout.LayoutParams(-1,dp(46)));
        enable.setOnClickListener(v->enableQuickSharePermissions());
    }

    private void enableQuickSharePermissions(){
        if(Build.VERSION.SDK_INT<=28
                && checkSelfPermission(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            boolean asked=prefs.getBoolean("quickShareStoragePermissionAsked",false);
            if(asked&&!shouldShowRequestPermissionRationale(android.Manifest.permission.WRITE_EXTERNAL_STORAGE)){
                openAppPermissionSettings();
            }else{
                prefs.edit().putBoolean("quickShareStoragePermissionAsked",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.WRITE_EXTERNAL_STORAGE},
                        STORAGE_PERMISSION_REQUEST);
            }
            return;
        }
        if(Build.VERSION.SDK_INT>=33
                && checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS)
                        !=android.content.pm.PackageManager.PERMISSION_GRANTED){
            android.content.SharedPreferences prefs=getPreferences(MODE_PRIVATE);
            boolean asked=prefs.getBoolean("quickShareNotificationPermissionAsked",false);
            if(asked&&!shouldShowRequestPermissionRationale(android.Manifest.permission.POST_NOTIFICATIONS)){
                openNotificationSettings();
            }else{
                prefs.edit().putBoolean("quickShareNotificationPermissionAsked",true).apply();
                requestPermissions(new String[]{android.Manifest.permission.POST_NOTIFICATIONS},
                        TRANSFER_NOTIFICATION_PERMISSION_REQUEST);
            }
            return;
        }
        openNotificationSettings();
    }

    private void openNotificationSettings(){
        Intent settings=new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                .putExtra(Settings.EXTRA_APP_PACKAGE,getPackageName());
        startActivity(settings);
    }

    private void openAppPermissionSettings(){
        Intent settings=new Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS)
                .setData(Uri.fromParts("package",getPackageName(),null));
        startActivity(settings);
    }

    private void createConnectionNotificationChannel(){
        if(Build.VERSION.SDK_INT<Build.VERSION_CODES.O) return;
        NotificationChannel channel=new NotificationChannel(
                CONNECTION_NOTIFICATION_CHANNEL,
                "Desktop connection requests",
                NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Approval requests from paired SyncSphere desktops.");
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager!=null) manager.createNotificationChannel(channel);
    }

    private void postConnectionNotification(String requestId, String deviceName, String desktopId){
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager==null) return;
        Intent intent=new Intent(this,MainActivity.class)
                .setFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP|Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(EXTRA_CONNECT_REQUEST_ID,requestId)
                .putExtra(EXTRA_CONNECT_DEVICE_NAME,deviceName)
                .putExtra(EXTRA_CONNECT_DESKTOP_ID,desktopId);
        PendingIntent contentIntent=PendingIntent.getActivity(
                this,
                CONNECTION_NOTIFICATION_ID,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE);
        Notification notification=new Notification.Builder(this,CONNECTION_NOTIFICATION_CHANNEL)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle("SyncSphere connection request")
                .setContentText(deviceName+" wants to connect to this phone.")
                .setStyle(new Notification.BigTextStyle().bigText(
                        deviceName+" wants to open the paired desktop session. Tap to approve or deny."))
                .setContentIntent(contentIntent)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setPriority(Notification.PRIORITY_HIGH)
                .build();
        manager.notify(CONNECTION_NOTIFICATION_ID,notification);
    }

    private void clearConnectionNotification(){
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager!=null) manager.cancel(CONNECTION_NOTIFICATION_ID);
    }

    private void startPairingMonitor(){
        if(!isPaired) return;
        String ws=normalizeWebSocketUrl(appPairingServer);
        if(ws==null||appPairingCode.isEmpty()) return;
        Intent serviceIntent=new Intent(this,PairingNotificationService.class)
                .putExtra("websocketUrl",ws)
                .putExtra("deviceId",pairingDeviceId)
                .putExtra("pairingCode",appPairingCode)
                .putExtra("activeDesktopId",activeDesktopId)
                .putExtra("token",fileAccessToken);
        ContextCompat.startForegroundService(this,serviceIntent);
    }

    private void stopPairingMonitor(){
        getSharedPreferences("syncsphere_notification_monitor",MODE_PRIVATE).edit().clear().apply();
        stopService(new Intent(this,PairingNotificationService.class));
    }

    private void showConnectionRequest(String requestId, String deviceName, String desktopId){
        if(!isPaired || requestId.equals(pendingConnectionRequestId)) return;
        if(desktopId==null||desktopId.isEmpty()) return;
        clearConnectionNotification();
        pendingConnectionRequestId=requestId;
        pendingConnectionDeviceName=deviceName;
        pendingConnectionDesktopId=desktopId;
        if(!isConnected) showPairing();
    }

    private void requestDesktopConnection(Button connectButton, TextView requestStatus,String desktopId){
        if(fileService==null||fileAccessToken.isEmpty()||pairingDeviceId.isEmpty()||desktopId.isEmpty()){
            connectButton.setEnabled(true);
            connectButton.setText("Connect");
            requestStatus.setText("This desktop is unavailable. Refresh the desktop list and try again.");
            return;
        }
        fileService.requestConnection(appPairingServer,fileAccessToken,pairingDeviceId,desktopId,
                new AndroidFileService.ResultCallback(){
                    @Override public void onSuccess(String response){
                        try{
                            String requestId=new JSONObject(response).getString("requestId");
                            outgoingConnectionRequestId=requestId;
                            outgoingConnectionDesktopId=desktopId;
                            getPreferences(MODE_PRIVATE).edit()
                                    .putString("outgoingConnectionRequestId",requestId)
                                    .putString("outgoingConnectionDesktopId",desktopId).apply();
                            runOnUiThread(()->{
                                requestStatus.setText("Connection request sent. Waiting for desktop approval.");
                                connectButton.setText("Waiting for approval");
                                refreshDesktopInstallations();
                            });
                        }catch(Exception error){
                            runOnUiThread(()->{
                                connectButton.setEnabled(true);
                                connectButton.setText("Connect");
                                requestStatus.setText("Could not read the connection request.");
                            });
                        }
                    }
                    @Override public void onError(String error){
                        runOnUiThread(()->{
                            connectButton.setEnabled(true);
                            connectButton.setText("Connect");
                            requestStatus.setText("Could not request a connection: "+error);
                        });
                    }
                    @Override public void onUnauthorized(String error){
                        runOnUiThread(()->handlePairingRevoked(error));
                    }
                });
    }

    private void checkOutgoingConnection(){
        if(outgoingConnectionRequestId.isEmpty()||fileService==null||fileAccessToken.isEmpty()) return;
        String requestId=outgoingConnectionRequestId;
        fileService.getConnectionStatus(appPairingServer,fileAccessToken,requestId,
                new AndroidFileService.ResultCallback(){
                    @Override public void onSuccess(String response){
                        try{
                            JSONObject result=new JSONObject(response);
                            String status=result.optString("status","");
                            if("APPROVED".equals(status)) handleOutgoingConnectionResponse(requestId,true);
                            else if("REJECTED".equals(status)||"EXPIRED".equals(status)||"CANCELLED".equals(status))
                                handleOutgoingConnectionResponse(requestId,false);
                        }catch(Exception ignored){}
                    }
                    @Override public void onError(String error){}
                    @Override public void onUnauthorized(String error){
                        runOnUiThread(()->handlePairingRevoked(error));
                    }
                });
    }

    private void handleOutgoingConnectionResponse(String requestId, boolean approved){
        if(!requestId.equals(outgoingConnectionRequestId)) return;
        String connectedDesktopId=outgoingConnectionDesktopId;
        outgoingConnectionRequestId="";
        outgoingConnectionDesktopId="";
        getPreferences(MODE_PRIVATE).edit()
                .remove("outgoingConnectionRequestId")
                .remove("outgoingConnectionDesktopId")
                .apply();
        runOnUiThread(()->{
            if(approved){
                activeDesktopId=connectedDesktopId;
                hasActiveDesktopSession=true;
                isConnected=true;
                startPairingMonitor();
                setFeatureTabsVisible(true);
                refreshDesktopInstallations();
                showScreenShare();
            }else{
                hasActiveDesktopSession=false;
                isConnected=false;
                setFeatureTabsVisible(false);
                showPairing();
                if(pairingStatus!=null) pairingStatus.setText("The desktop declined or the connection request expired.");
            }
        });
    }

    private void respondToConnection(String requestId, boolean approved){
        if(fileService==null || fileAccessToken.isEmpty()||pendingConnectionDesktopId.isEmpty()){
            pendingConnectionRequestId="";
            pendingConnectionDesktopId="";
            return;
        }
        String desktopId=pendingConnectionDesktopId;
        fileService.respondToConnection(appPairingServer,fileAccessToken,requestId,desktopId,approved,
                new AndroidFileService.ResultCallback(){
                    @Override public void onSuccess(String response){
                        pendingConnectionRequestId="";
                        pendingConnectionDeviceName="";
                        pendingConnectionDesktopId="";
                        clearConnectionNotification();
                        runOnUiThread(()->{
                            if(approved){
                                activeDesktopId=desktopId;
                                hasActiveDesktopSession=true;
                                isConnected=true;
                                startPairingMonitor();
                                setFeatureTabsVisible(true);
                                refreshDesktopInstallations();
                                showScreenShare();
                            }else if(!isConnected){
                                setFeatureTabsVisible(false);
                                showPairing();
                            }
                        });
                    }
                    @Override public void onError(String error){
                        pendingConnectionRequestId="";
                        pendingConnectionDeviceName="";
                        pendingConnectionDesktopId="";
                        clearConnectionNotification();
                        runOnUiThread(()->{
                            if(pairingStatus!=null) pairingStatus.setText("Could not respond to the connection request: "+error);
                        });
                    }
                    @Override public void onUnauthorized(String error){
                        pendingConnectionRequestId="";
                        pendingConnectionDeviceName="";
                        pendingConnectionDesktopId="";
                        clearConnectionNotification();
                        runOnUiThread(()->handlePairingRevoked(error));
                    }
                });
    }

    private boolean isPairingRevocationMessage(JSONObject message){
        if("unpaired".equals(message.optString("type"))) return true;
        if(!"SESSION_END".equals(message.optString("type"))) return false;
        try{
            return "UNPAIRED".equals(new JSONObject(message.optString("payload","{}"))
                    .optString("reason"));
        }catch(Exception ignored){
            return false;
        }
    }

    private void verifyStoredPairing(){
        String pairingServer=normalizeWebSocketUrl(appPairingServer);
        if(!isPaired||fileService==null||pairingServer==null) return;
        fileService.validatePairing(pairingServer,fileAccessToken,new AndroidFileService.ResultCallback(){
            @Override public void onSuccess(String response){}
            @Override public void onError(String error){}
            @Override public void onUnauthorized(String error){
                runOnUiThread(()->handlePairingRevoked("This phone was unpaired from the desktop."));
            }
        });
    }

    private void handlePairingRevoked(String message){
        if(!isPaired) return;
        clearLocalPairing();
        showPairing();
        if(pairingStatus!=null) pairingStatus.setText(message);
    }

    private void buildFilesUi(LinearLayout box){
        box.addView(heading("Direct file transfer"));
        box.addView(subtitle("Files move directly between this phone and your paired desktop. SyncSphere does not upload them."),bottomMargin(18));
        addQuickSharePermissionNotice(box);

        LinearLayout accountCard=card(box);
        fileStatus=subtitle(fileAccessToken.isEmpty()
                ? "Pair this phone from the Pair device tab before transferring files."
                : "Choose a file to send directly to the desktop.");
        accountCard.addView(fileStatus,bottomMargin(12));
        if(fileAccessToken.isEmpty()){
            return;
        }

        Button send=primaryButton("Choose file to send to desktop");
        accountCard.addView(send,bottomMargin(8));
        send.setOnClickListener(v->chooseFileToUpload());
        retryFileTransferButton=secondaryButton("Retry last failed file");
        retryFileTransferButton.setVisibility(View.GONE);
        accountCard.addView(retryFileTransferButton,bottomMargin(8));
        retryFileTransferButton.setOnClickListener(v->{
            Uri retry=lastFailedFileUri;
            if(retry!=null){
                lastFailedFileUri=null;
                retryFileTransferButton.setVisibility(View.GONE);
                sendSelectedFile(retry);
            }
        });
        cancelFileTransferButton=secondaryButton("Cancel transfer");
        cancelFileTransferButton.setVisibility(View.GONE);
        accountCard.addView(cancelFileTransferButton,bottomMargin(8));
        cancelFileTransferButton.setOnClickListener(v->{
            P2PFileTransferManager manager=outgoingFileTransfers;
            outgoingFileTransfers=null;
            if(manager!=null){
                manager.cancel();
                manager.close();
            }
            directTransferBusy=false;
            pendingFileUris.clear();
            currentFileUri=null;
            cancelFileTransferButton.setVisibility(View.GONE);
            if(fileStatus!=null)fileStatus.setText("Transfer cancelled.");
        });
        fileHistory=subtitle(loadTransferHistory());
        accountCard.addView(heading("Recent transfers"),bottomMargin(6));
        accountCard.addView(fileHistory,bottomMargin(8));
    }

    private void chooseFileToUpload(){
        Intent intent=new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType("*/*");
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
        startActivityForResult(intent,FILE_PICK_REQUEST);
    }

    private void sendSelectedFile(Uri uri){
        if(directTransferBusy){
            fileStatus.setText("A direct transfer is already in progress.");
            return;
        }
        String ws=normalizeWebSocketUrl(appPairingServer);
        if(ws==null||appPairingCode.isEmpty()||pairingDeviceId.isEmpty()){
            fileStatus.setText("Pair this phone again before sending files.");
            return;
        }
        currentFileUri=uri;
        lastFailedFileUri=null;
        directTransferBusy=true;
        if(cancelFileTransferButton!=null)cancelFileTransferButton.setVisibility(View.VISIBLE);
        fileStatus.setText("Connecting directly to the desktop…");
        if(outgoingFileTransfers==null) outgoingFileTransfers=new P2PFileTransferManager(this,ws,appPairingCode,pairingDeviceId,fileAccessToken,
                new P2PFileTransferManager.Listener(){
                    @Override public void onStatus(String message){runOnUiThread(()->{
                        if(fileStatus!=null)fileStatus.setText(message);
                        if("File sent.".equals(message)||"Transfer cancelled.".equals(message)){
                            directTransferBusy=false;
                            if(cancelFileTransferButton!=null)cancelFileTransferButton.setVisibility(View.GONE);
                            if("File sent.".equals(message)){
                                addTransferHistory(currentFileUri,"Sent");
                                currentFileUri=null;
                                sendNextQueuedFile();
                            }else if(outgoingFileTransfers!=null){
                                outgoingFileTransfers.close();outgoingFileTransfers=null;
                            }
                        }
                    });}
                    @Override public void onReceived(String name,String location){ }
                    @Override public void onError(String message){runOnUiThread(()->{
                        directTransferBusy=false;
                        lastFailedFileUri=currentFileUri;
                        if(cancelFileTransferButton!=null)cancelFileTransferButton.setVisibility(View.GONE);
                        if(retryFileTransferButton!=null)retryFileTransferButton.setVisibility(View.VISIBLE);
                        if(fileStatus!=null)fileStatus.setText("Transfer failed: "+message);
                        if(outgoingFileTransfers!=null){outgoingFileTransfers.close();outgoingFileTransfers=null;}
                    });}
                });
        outgoingFileTransfers.sendFile(uri);
    }

    private void sendNextQueuedFile(){
        Uri next=pendingFileUris.pollFirst();
        if(next==null){
            if(cancelFileTransferButton!=null)cancelFileTransferButton.setVisibility(View.GONE);
            if(fileStatus!=null)fileStatus.setText("All selected files sent.");
            return;
        }
        sendSelectedFile(next);
    }

    private void addTransferHistory(Uri uri,String direction){
        if(uri==null)return;
        String name;
        try{name=fileNameForHistory(uri);}catch(Exception ignored){name="File";}
        String old=getPreferences(MODE_PRIVATE).getString("fileTransferHistory","");
        String line=direction+" · "+name;
        String next=line+(old.isEmpty()?"":"\n"+old);
        String[] lines=next.split("\\n");
        StringBuilder limited=new StringBuilder();
        for(int i=0;i<Math.min(lines.length,8);i++){
            if(i>0)limited.append('\n');
            limited.append(lines[i]);
        }
        getPreferences(MODE_PRIVATE).edit().putString("fileTransferHistory",limited.toString()).apply();
        if(fileHistory!=null)fileHistory.setText(limited.toString());
    }

    private String loadTransferHistory(){
        String history=getPreferences(MODE_PRIVATE).getString("fileTransferHistory","");
        return history.isEmpty()?"No transfers yet.":history;
    }

    private String fileNameForHistory(Uri uri){
        try(android.database.Cursor cursor=getContentResolver().query(uri,
                new String[]{android.provider.OpenableColumns.DISPLAY_NAME},null,null,null)){
            if(cursor!=null&&cursor.moveToFirst()){
                int index=cursor.getColumnIndex(android.provider.OpenableColumns.DISPLAY_NAME);
                if(index>=0)return cursor.getString(index);
            }
        }
        return "File";
    }

    private void ensureFileTransferManager(){
        if(outgoingFileTransfers!=null||!isPaired||fileAccessToken.isEmpty()) return;
        String ws=normalizeWebSocketUrl(appPairingServer);
        if(ws==null||appPairingCode.isEmpty()||pairingDeviceId.isEmpty()) return;
        outgoingFileTransfers=new P2PFileTransferManager(this,ws,appPairingCode,pairingDeviceId,fileAccessToken,
                new P2PFileTransferManager.Listener(){
                    @Override public void onStatus(String message){
                        runOnUiThread(()->{
                            if(fileStatus!=null) fileStatus.setText(message);
                            if("File sent.".equals(message)){
                                directTransferBusy=false;
                                if(cancelFileTransferButton!=null) cancelFileTransferButton.setVisibility(View.GONE);
                            }
                        });
                    }
                    @Override public void onReceived(String name,String location){
                        runOnUiThread(()->{
                            if(fileStatus!=null) fileStatus.setText("Received "+name+" in "+location);
                            postFileReceivedNotification(name,location);
                        });
                    }
                    @Override public void onError(String message){
                        runOnUiThread(()->{ if(fileStatus!=null) fileStatus.setText("Transfer failed: "+message); });
                    }
                });
    }

    private void postFileReceivedNotification(String fileName,String location){
        NotificationManager manager=getSystemService(NotificationManager.class);
        if(manager==null) return;
        if(Build.VERSION.SDK_INT>=Build.VERSION_CODES.O){
            NotificationChannel channel=new NotificationChannel(
                    QUICK_SHARE_NOTIFICATION_CHANNEL,"File transfers",NotificationManager.IMPORTANCE_HIGH);
            channel.setDescription("Notifications when SyncSphere receives a file.");
            manager.createNotificationChannel(channel);
        }
        Notification.Builder builder=Build.VERSION.SDK_INT>=Build.VERSION_CODES.O
                ?new Notification.Builder(this,QUICK_SHARE_NOTIFICATION_CHANNEL)
                :new Notification.Builder(this);
        manager.notify(FILE_RECEIVED_NOTIFICATION_ID,builder
                .setSmallIcon(android.R.drawable.stat_sys_download_done)
                .setContentTitle("File received")
                .setContentText(fileName+" saved to "+location)
                .setAutoCancel(true)
                .setCategory(Notification.CATEGORY_PROGRESS)
                .build());
    }

    private void buildScreenShareUi(LinearLayout box, boolean remoteControl){
        allowRemoteControl=remoteControl;
        TextView title=heading(remoteControl?"Remote Access":"Screen Mirroring");
        box.addView(title);
        box.addView(subtitle(remoteControl
                ? "Mirror and control this phone from your paired SyncSphere desktop."
                : "Share this phone's screen with your paired SyncSphere desktop."),bottomMargin(18));
        LinearLayout card=card(box);
        serverInput=editText("ws://desktop-ip:8080/ws",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        serverInput.setText(appPairingServer);
        sessionInput=editText("Enter the code shown on desktop",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        sessionInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        sessionInput.setText(appPairingCode);
        status=subtitle("Disconnected");
        card.addView(status,bottomMargin(12));
        if(remoteControl){
            remoteControlConsent=new CheckBox(this);
            remoteControlConsent.setText("Allow remote control during this session");
            remoteControlConsent.setChecked(true);
            remoteControlConsent.setTextColor(COLOR_NAVY);
            remoteControlConsent.setOnCheckedChangeListener((button, checked)->allowRemoteControl=checked);
            card.addView(remoteControlConsent,bottomMargin(10));
        }else{
            remoteControlConsent=null;
            card.addView(subtitle("Remote controls are disabled in Screen Mirroring."),bottomMargin(10));
        }
        startButton=primaryButton(remoteControl?"Start remote access":"Start screen mirroring");
        card.addView(startButton,new LinearLayout.LayoutParams(-1,dp(50)));
        disconnectButton=secondaryButton("Disconnect");
        disconnectButton.setEnabled(false);
        LinearLayout.LayoutParams disconnectParams=new LinearLayout.LayoutParams(-1,dp(50));
        disconnectParams.topMargin=dp(10);
        disconnectParams.bottomMargin=dp(10);
        card.addView(disconnectButton,disconnectParams);
        disconnectButton.setOnClickListener(v->disconnectScreenShare());
        if(remoteControl){
            Button accessibility=secondaryButton("Enable remote touch permission");
            LinearLayout.LayoutParams permissionParams=bottomMargin(0);
            permissionParams.topMargin=dp(10);
            card.addView(accessibility,permissionParams);
            accessibility.setOnClickListener(v->startActivity(new Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)));
        }
        startButton.setOnClickListener(v->beginCapture());
    }

    private void buildClipboxUi(LinearLayout box){
        box.addView(heading("Clipbox"));
        box.addView(subtitle("Share notes, links, and copied text with your paired desktop."),bottomMargin(18));

        LinearLayout roomCard=card(box);
        clipServerInput=editText("ws://desktop-ip:8080/ws",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI);
        clipServerInput.setText(appPairingServer);
        clipRoomInput=editText("Enter a 4-12 character code",InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_CAP_CHARACTERS);
        clipRoomInput.setFilters(new android.text.InputFilter[]{new android.text.InputFilter.LengthFilter(12)});
        clipRoomInput.setText(appPairingCode);
        LinearLayout connectionRow=new LinearLayout(this);
        connectionRow.setGravity(Gravity.CENTER_VERTICAL);
        Button join=primaryButton("Join room");
        clipJoinButton=join;
        connectionRow.addView(join,new LinearLayout.LayoutParams(-1,dp(48)));
        roomCard.addView(connectionRow,bottomMargin(12));
        LinearLayout statusRow=new LinearLayout(this);
        statusRow.setGravity(Gravity.CENTER_VERTICAL);
        clipStatus=subtitle("Not connected");
        statusRow.addView(clipStatus,new LinearLayout.LayoutParams(0,-2,1));
        clipDeviceCount=subtitle("");
        statusRow.addView(clipDeviceCount);
        roomCard.addView(statusRow);
        join.setOnClickListener(v->{
            if(clipboxClient!=null && clipboxClient.isConnected()) leaveClipbox();
            else connectClipbox(appPairingCode);
        });
        if(clipboxClient!=null && clipboxClient.isConnected()){
            clipRoomInput.setEnabled(false);
            clipJoinButton.setText("Leave room");
            clipStatus.setText("Connected to your paired devices");
            clipDeviceCount.setText(currentClipDeviceCount+" "+(currentClipDeviceCount==1?"device":"devices"));
        }

        LinearLayout composeCard=card(box);
        composeCard.addView(fieldLabel("Write a clip"));
        clipTextInput=new EditText(this);
        clipTextInput.setGravity(Gravity.TOP|Gravity.START);
        clipTextInput.setTextSize(17);
        clipTextInput.setHint("Paste or type something to share…");
        clipTextInput.setMinLines(6);
        clipTextInput.setMaxLines(12);
        clipTextInput.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_FLAG_MULTI_LINE|InputType.TYPE_TEXT_FLAG_CAP_SENTENCES);
        clipTextInput.setMinHeight(dp(150));
        clipTextInput.setPadding(dp(16),dp(16),dp(16),dp(16));
        clipTextInput.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
        clipTextInput.setText(clipDraft);
        composeCard.addView(clipTextInput,bottomMargin(10));
        clipCount=subtitle("0 / 20,000");
        clipCount.setGravity(Gravity.RIGHT);
        composeCard.addView(clipCount,bottomMargin(10));
        clipTextInput.addTextChangedListener(new android.text.TextWatcher(){
            public void beforeTextChanged(CharSequence s,int start,int count,int after){}
            public void onTextChanged(CharSequence s,int start,int before,int count){
                clipDraft=s.toString();
                if(clipCount!=null)clipCount.setText(s.length()+" / 20,000");
            }
            public void afterTextChanged(android.text.Editable e){}
        });
        LinearLayout actions=new LinearLayout(this);
        Button send=primaryButton("Send clip");
        actions.addView(send,new LinearLayout.LayoutParams(0,dp(48),1));
        Button paste=secondaryButton("Paste & send");
        LinearLayout.LayoutParams pasteParams=new LinearLayout.LayoutParams(0,dp(48),1);
        pasteParams.leftMargin=dp(8);
        actions.addView(paste,pasteParams);
        composeCard.addView(actions,bottomMargin(10));
        clipAutoCopy=new CheckBox(this);
        clipAutoCopy.setText("Auto-copy clips from other devices");
        clipAutoCopy.setTextColor(COLOR_MUTED);
        clipAutoCopy.setTextSize(13);
        clipAutoCopy.setButtonTintList(android.content.res.ColorStateList.valueOf(COLOR_ORANGE));
        clipAutoCopy.setChecked(getPreferences(MODE_PRIVATE).getBoolean("clipAutoCopy",false));
        composeCard.addView(clipAutoCopy);
        send.setOnClickListener(v->sendClip());
        paste.setOnClickListener(v->pasteAndSendClip());
        clipAutoCopy.setOnCheckedChangeListener((button,checked)->getPreferences(MODE_PRIVATE).edit().putBoolean("clipAutoCopy",checked).apply());

        LinearLayout listCard=card(box);
        LinearLayout listHeader=new LinearLayout(this);
        listHeader.setGravity(Gravity.CENTER_VERTICAL);
        TextView listTitle=fieldLabel("Shared clips");
        listHeader.addView(listTitle,new LinearLayout.LayoutParams(0,-2,1));
        Button clear=secondaryButton("Clear");
        listHeader.addView(clear);
        listCard.addView(listHeader,bottomMargin(10));
        clipList=new LinearLayout(this);
        clipList.setOrientation(LinearLayout.VERTICAL);
        TextView empty=subtitle("Connect to your paired devices to view clips.");
        empty.setGravity(Gravity.CENTER);
        empty.setPadding(dp(12),dp(20),dp(12),dp(20));
        listCard.addView(clipList);
        clipList.addView(empty);
        if(clipboxClient!=null&&clipboxClient.isConnected()) renderClipItems(currentClipItems);
        clear.setOnClickListener(v->{
            if(clipboxClient!=null && clipboxClient.isConnected()){
                new AlertDialog.Builder(this).setTitle("Clear room clips?")
                        .setMessage("This removes all clips for every device in this room.")
                        .setNegativeButton("Cancel",null)
                        .setPositiveButton("Clear", (dialog,which)->sendClipboxAction("clear",new JSONObject()))
                        .show();
            }
        });
        if(clipboxClient==null||!clipboxClient.isConnected()){
            connectClipbox(appPairingCode);
        }
    }

    private Button makeTab(String label){
        Button button=new Button(this);
        button.setText(label);
        button.setAllCaps(false);
        button.setTextSize(11);
        button.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        button.setGravity(Gravity.CENTER);
        button.setTextAlignment(View.TEXT_ALIGNMENT_CENTER);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setPadding(dp(8),0,dp(8),0);
        button.setStateListAnimator(null);
        return button;
    }

    private LinearLayout.LayoutParams tabParams(){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(0,dp(54),1);
        params.rightMargin=dp(2);
        return params;
    }

    private void styleTab(Button button,boolean selected){
        button.setTextColor(selected?COLOR_ORANGE:COLOR_MUTED);
        button.setBackground(roundRect(selected?COLOR_ORANGE_LIGHT:COLOR_WHITE,dp(12),
                selected?COLOR_ORANGE_LIGHT:Color.TRANSPARENT));
    }

    private LinearLayout card(LinearLayout parent){
        LinearLayout card=new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setPadding(dp(18),dp(18),dp(18),dp(18));
        card.setBackground(roundRect(COLOR_WHITE,dp(18),COLOR_LINE));
        LinearLayout.LayoutParams params=bottomMargin(14);
        parent.addView(card,params);
        return card;
    }

    private TextView heading(String value){
        TextView view=new TextView(this);
        view.setText(value);
        view.setTextColor(COLOR_NAVY);
        view.setTextSize(24);
        view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        view.setGravity(Gravity.START);
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        view.setLineSpacing(0,1.05f);
        return view;
    }

    private TextView subtitle(String value){
        TextView view=new TextView(this);
        view.setText(value);
        view.setTextColor(COLOR_MUTED);
        view.setTextSize(13);
        view.setGravity(Gravity.START);
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        view.setLineSpacing(0,1.15f);
        return view;
    }

    private TextView fieldLabel(String value){
        TextView view=new TextView(this);
        view.setText(value);
        view.setTextColor(COLOR_NAVY);
        view.setTextSize(13);
        view.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        view.setGravity(Gravity.START);
        view.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        view.setPadding(0,0,0,dp(7));
        return view;
    }

    private EditText editText(String hint,int inputType){
        EditText input=new EditText(this);
        input.setSingleLine(true);
        input.setTextSize(16);
        input.setHint(hint);
        input.setInputType(inputType);
        input.setTextAlignment(View.TEXT_ALIGNMENT_VIEW_START);
        input.setMinHeight(dp(56));
        input.setPadding(dp(16),0,dp(16),0);
        input.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
        return input;
    }

    private Button primaryButton(String text){
        Button button=new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(Color.WHITE);
        button.setTextSize(14);
        button.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setPadding(dp(14),0,dp(14),0);
        button.setStateListAnimator(null);
        button.setBackground(roundRect(COLOR_ORANGE,dp(12)));
        return button;
    }

    private Button secondaryButton(String text){
        Button button=new Button(this);
        button.setText(text);
        button.setAllCaps(false);
        button.setTextColor(COLOR_ORANGE);
        button.setTextSize(13);
        button.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        button.setMinHeight(0);
        button.setMinWidth(0);
        button.setPadding(dp(14),0,dp(14),0);
        button.setStateListAnimator(null);
        button.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
        return button;
    }

    private GradientDrawable roundRect(int color,int radius){
        GradientDrawable drawable=new GradientDrawable();
        drawable.setColor(color);
        drawable.setCornerRadius(radius);
        return drawable;
    }

    private GradientDrawable roundRect(int color,int radius,int strokeColor){
        GradientDrawable drawable=roundRect(color,radius);
        drawable.setStroke(dp(1),strokeColor);
        return drawable;
    }

    private LinearLayout.LayoutParams bottomMargin(int margin){
        LinearLayout.LayoutParams params=new LinearLayout.LayoutParams(-1,-2);
        params.bottomMargin=dp(margin);
        return params;
    }

    private int dp(int value){
        return Math.round(value*getResources().getDisplayMetrics().density);
    }

    private String serverUrl(){
        android.content.SharedPreferences preferences=getPreferences(MODE_PRIVATE);
        String configuredUrl=configuredServerUrl();
        return configuredUrl==null||configuredUrl.isEmpty()
                ?preferences.getString("serverUrl","")
                :configuredUrl;
    }

    private String stored(android.content.SharedPreferences primary,
                          android.content.SharedPreferences fallback,
                          String key, String defaultValue){
        String value=primary.getString(key,"");
        if(value!=null&&!value.isEmpty()) return value;
        return fallback.getString(key,defaultValue);
    }

    private String configuredServerUrl(){
        String configuredUrl=BuildConfig.BACKEND_WS_URL.trim();
        if(configuredUrl.isEmpty()) return null;
        String normalizedUrl=normalizeWebSocketUrl(configuredUrl);
        return normalizedUrl==null?configuredUrl:normalizedUrl;
    }

    private void connectClipbox(String requestedRoom){
        String normalized=requestedRoom.trim().toUpperCase(Locale.ROOT);
        if(!normalized.matches("[A-Z0-9]{4,12}")){
            clipStatus.setText("The paired room is unavailable. Re-pair this phone and reload.");
            return;
        }
        String url=normalizeWebSocketUrl(clipServerInput.getText().toString());
        if(url==null){
            clipStatus.setText("The paired server address is invalid. Re-pair this phone.");
            return;
        }
        if(clipboxClient!=null) clipboxClient.close();
        if(deviceRegistered) updateDevicePresence(false);
        clipRoom=normalized;
        getPreferences(MODE_PRIVATE).edit().putString("clipRoom",clipRoom).apply();
        clipRoomInput.setText(clipRoom);
        clipRoomInput.setEnabled(false);
        clipJoinButton.setText("Connecting…");
        clipStatus.setText("Connecting…");
        clipDeviceCount.setText("");
        seenClipIds.clear();
        clipInitialStateReceived=false;
        renderClipItems(new JSONArray());
        final ClipboxClient[] clientHolder=new ClipboxClient[1];
        clientHolder[0]=new ClipboxClient(url,clipRoom,fileAccessToken,new ClipboxClient.Listener(){
            public void onConnected(){
                runOnUiThread(()->{
                    if(clipStatus!=null) clipStatus.setText("Connected · joining room…");
                    clientHolder[0].send(clipDeviceId,"join",new JSONObject());
                });
            }
            public void onMessage(JSONObject message){
                runOnUiThread(()->handleClipboxMessage(message));
            }
            public void onError(String error){
                runOnUiThread(()->{
                    if(clipStatus!=null) clipStatus.setText("Connection issue: "+error);
                    if(clipRoomInput!=null) clipRoomInput.setEnabled(true);
                    if(clipJoinButton!=null) clipJoinButton.setText("Join room");
                });
            }
        });
        clipboxClient=clientHolder[0];
        clipboxClient.connect();
    }

    private void leaveClipbox(){
        if(clipboxClient!=null){clipboxClient.close();clipboxClient=null;}
        if(deviceRegistered) updateDevicePresence(false);
        clipRoomInput.setEnabled(true);
        clipJoinButton.setText("Join room");
        clipStatus.setText("Left room");
        clipDeviceCount.setText("");
        currentClipItems=new JSONArray();
        currentClipDeviceCount=0;
        seenClipIds.clear();
        renderClipItems(currentClipItems);
    }

    private String normalizeWebSocketUrl(String raw){
        if(raw==null) return null;
        String url=raw.trim();
        if(url.startsWith("http://")) url="ws://"+url.substring(7);
        else if(url.startsWith("https://")) url="wss://"+url.substring(8);
        android.net.Uri parsed=android.net.Uri.parse(url);
        if((!"ws".equals(parsed.getScheme())&&!"wss".equals(parsed.getScheme()))
                ||parsed.getHost()==null||parsed.getHost().isBlank()) return null;
        if(!url.endsWith("/ws")) url=url.endsWith("/")?url+"ws":url+"/ws";
        return url;
    }

    private void handleClipboxMessage(JSONObject message){
        String type=message.optString("type");
        if(type.equals("unpaired")){
            runOnUiThread(()->handlePairingRevoked("This phone was unpaired from the desktop."));
            return;
        }
        if(type.equals("error")){
            if(clipStatus!=null) clipStatus.setText("Room error: "+message.optString("reason","Request failed"));
            return;
        }
        if(type.equals("state")){
            JSONArray items=message.optJSONArray("items");
            if(items==null) items=new JSONArray();
            if(!clipInitialStateReceived){
                for(int i=0;i<items.length();i++) seenClipIds.add(items.optJSONObject(i)==null?"":items.optJSONObject(i).optString("id"));
                clipInitialStateReceived=true;
            }else if(clipAutoCopy!=null && clipAutoCopy.isChecked() && items.length()>0){
                JSONObject newest=items.optJSONObject(0);
                if(newest!=null){
                    String id=newest.optString("id");
                    if(!newest.optString("deviceId").equals(clipDeviceId) && !seenClipIds.contains(id)){
                        setAndroidClipboard(newest.optString("text"));
                    }
                }
            }
            for(int i=0;i<items.length();i++){
                JSONObject item=items.optJSONObject(i);
                if(item!=null) seenClipIds.add(item.optString("id"));
            }
            if(clipStatus!=null) clipStatus.setText("Connected to your paired devices");
            if(!deviceRegistered) updateDevicePresence(true);
            if(clipDeviceCount!=null){
                int count=message.optInt("devices",0);
                currentClipDeviceCount=count;
                clipDeviceCount.setText(count+" "+(count==1?"device":"devices"));
            }
            currentClipItems=items;
            if(clipJoinButton!=null) clipJoinButton.setText("Leave room");
            renderClipItems(items);
        }
    }

    private void renderClipItems(JSONArray items){
        if(clipList==null) return;
        clipList.removeAllViews();
        if(items.length()==0){
            TextView empty=subtitle(clipboxClient!=null&&clipboxClient.isConnected()
                    ?"Nothing shared here yet. Send the first clip."
                    :"Connect to your paired devices to view clips.");
            empty.setGravity(Gravity.CENTER);
            empty.setPadding(dp(12),dp(20),dp(12),dp(20));
            clipList.addView(empty);
            return;
        }
        for(int i=0;i<items.length();i++){
            JSONObject item=items.optJSONObject(i);
            if(item==null) continue;
            String id=item.optString("id");
            String value=item.optString("text");
            LinearLayout row=new LinearLayout(this);
            row.setGravity(Gravity.TOP);
            row.setPadding(dp(12),dp(12),dp(12),dp(12));
            row.setBackground(roundRect(COLOR_SURFACE,dp(12),COLOR_LINE));
            LinearLayout.LayoutParams rowParams=bottomMargin(8);
            clipList.addView(row,rowParams);
            LinearLayout content=new LinearLayout(this);
            content.setOrientation(LinearLayout.VERTICAL);
            row.addView(content,new LinearLayout.LayoutParams(0,-2,1));
            TextView clipText=new TextView(this);
            clipText.setText(value);
            clipText.setTextColor(COLOR_NAVY);
            clipText.setTextSize(14);
            clipText.setMaxLines(5);
            clipText.setEllipsize(android.text.TextUtils.TruncateAt.END);
            content.addView(clipText);
            TextView time=subtitle(formatClipTime(item.optString("ts")));
            time.setTextSize(11);
            LinearLayout.LayoutParams timeParams=bottomMargin(0);
            timeParams.topMargin=dp(7);
            content.addView(time,timeParams);
            LinearLayout buttons=new LinearLayout(this);
            buttons.setOrientation(LinearLayout.VERTICAL);
            LinearLayout.LayoutParams buttonsParams=new LinearLayout.LayoutParams(-2,-2);
            buttonsParams.leftMargin=dp(8);
            row.addView(buttons,buttonsParams);
            Button copy=secondaryButton("Copy");
            buttons.addView(copy);
            Button delete=secondaryButton("Delete");
            LinearLayout.LayoutParams deleteParams=bottomMargin(0);
            deleteParams.topMargin=dp(5);
            buttons.addView(delete,deleteParams);
            copy.setOnClickListener(v->setAndroidClipboard(value));
            delete.setOnClickListener(v->{
                try{sendClipboxAction("delete",new JSONObject().put("id",id));}
                catch(Exception error){clipStatus.setText("Could not delete clip: "+error.getMessage());}
            });
        }
    }

    private String formatClipTime(String value){
        try{
            java.time.Instant instant=java.time.Instant.parse(value);
            return java.time.format.DateTimeFormatter.ofPattern("MMM d, h:mm a",Locale.getDefault())
                    .withZone(java.time.ZoneId.systemDefault()).format(instant);
        }catch(Exception ignored){return value;}
    }

    private void sendClip(){
        if(clipTextInput==null) return;
        String value=clipTextInput.getText().toString();
        if(value.trim().isEmpty()){
            clipTextInput.setError("Type something to share");
            return;
        }
        if(value.length()>20000){
            clipTextInput.setError("Clips are limited to 20,000 characters");
            return;
        }
        try{
            sendClipboxAction("add",new JSONObject().put("text",value));
            clipTextInput.setText("");
        }catch(Exception error){
            clipStatus.setText("Could not send clip: "+error.getMessage());
        }
    }

    private void pasteAndSendClip(){
        if(clipboard==null||!clipboard.hasPrimaryClip()){
            clipStatus.setText("Your clipboard is empty.");
            return;
        }
        CharSequence contents=clipboard.getPrimaryClip().getItemAt(0).coerceToText(this);
        if(contents==null||contents.toString().trim().isEmpty()){
            clipStatus.setText("Your clipboard has no text to send.");
            return;
        }
        clipTextInput.setText(contents);
        sendClip();
    }

    private void sendClipboxAction(String type,JSONObject details){
        if(clipboxClient==null||!clipboxClient.isConnected()){
            clipStatus.setText("Join a room before sending clips.");
            return;
        }
        clipboxClient.send(clipDeviceId,type,details);
    }

    private void updateDevicePresence(boolean online){
        String rawUrl=clipServerInput==null?serverUrl():clipServerInput.getText().toString();
        String websocketUrl=normalizeWebSocketUrl(rawUrl);
        if(websocketUrl==null) return;
        if(online){
            registeredPresenceUrl=websocketUrl;
            deviceRegistered=true;
            devicePresenceClient.register(websocketUrl,deviceId,fileAccessToken);
        }else{
            deviceRegistered=false;
            String url=registeredPresenceUrl==null?websocketUrl:registeredPresenceUrl;
            devicePresenceClient.setOffline(url,deviceId,fileAccessToken);
            registeredPresenceUrl=null;
        }
    }

    private void setAndroidClipboard(String value){
        if(clipboard==null) return;
        clipboard.setPrimaryClip(ClipData.newPlainText("SyncSphere Clipbox",value));
        if(clipStatus!=null) clipStatus.setText("Copied incoming clip to Android clipboard.");
    }

    private void launchQrScanner(){
        IntentIntegrator scanner=new IntentIntegrator(this);
        scanner.setRequestCode(QR_SCAN_REQUEST);
        scanner.setDesiredBarcodeFormats(IntentIntegrator.QR_CODE);
        scanner.setPrompt("Scan the desktop's SyncSphere pairing QR");
        scanner.setBeepEnabled(false);
        scanner.setOrientationLocked(false);
        scanner.initiateScan();
    }

    private void handlePairingQr(String contents){
        try{
            android.net.Uri pairing=android.net.Uri.parse(contents);
            if(!"syncsphere".equals(pairing.getScheme())||!"pair".equals(pairing.getHost())){
                throw new IllegalArgumentException("This is not a SyncSphere pairing code.");
            }
            String type=pairing.getQueryParameter("type");
            String server=pairing.getQueryParameter("server");
            String pairId=pairing.getQueryParameter("pairId");
            String secret=pairing.getQueryParameter("secret");
            if(!"app".equals(type)||pairId==null||secret==null||server==null){
                throw new IllegalArgumentException("Only a new one-time app-pairing QR can be used here.");
            }
            String websocketUrl=normalizeWebSocketUrl(server);
            if(websocketUrl==null) throw new IllegalArgumentException("The QR does not contain a valid desktop server address.");
            if(isPaired){
                claimPairing(websocketUrl,pairId,secret,null);
                return;
            }
            getPreferences(MODE_PRIVATE).edit().putString("serverUrl",websocketUrl).apply();
            if(pairingServerInput!=null) pairingServerInput.setText(websocketUrl);
            claimPairing(websocketUrl,pairId,secret,null);
        }catch(Exception error){
            String message=error.getMessage()==null?"The QR code is invalid.":error.getMessage();
            if(pairingStatus!=null) pairingStatus.setText(message);
        }
    }

    private void beginCapture(){
        sessionId=appPairingCode;
        if(sessionId.isEmpty()){status.setText("Pair this phone first from the Pair device tab.");return;}
        captureRequestCancelled=false;
        if(startButton!=null) startButton.setEnabled(false);
        if(disconnectButton!=null) disconnectButton.setEnabled(true);
        projectionManager=(MediaProjectionManager)getSystemService(MEDIA_PROJECTION_SERVICE);
        Intent captureIntent;
        if(android.os.Build.VERSION.SDK_INT>=34){
            // Request the phone's complete default display instead of showing
            // Android's app/window source chooser.
            MediaProjectionConfig config=MediaProjectionConfig.createConfigForDefaultDisplay();
            captureIntent=projectionManager.createScreenCaptureIntent(config);
        }else{
            captureIntent=projectionManager.createScreenCaptureIntent();
        }
        startActivityForResult(captureIntent,CAPTURE_REQUEST);
    }

    private void disconnectScreenShare(){
        captureRequestCancelled=true;
        try{
            sendData(new JSONObject().put("type","SESSION_END").put("reason","ANDROID_DISCONNECTED"));
        }catch(Exception ignored){}
        if(signalingSocket!=null && signalingSocket.isConnected()){
            try{
                sendSignal("SESSION_END",new JSONObject().put("reason","ANDROID_DISCONNECTED"));
            }catch(Exception ignored){}
        }
        tearDownWebRTC();
        if(status!=null) status.setText("Screen sharing stopped. Your device remains connected.");
    }

    private void handleDesktopSessionDisconnected(){
        isConnected=false;
        hasActiveDesktopSession=false;
        activeDesktopId="";
        outgoingConnectionRequestId="";
        outgoingConnectionDesktopId="";
        getPreferences(MODE_PRIVATE).edit()
                .remove("outgoingConnectionRequestId")
                .remove("outgoingConnectionDesktopId").apply();
        setFeatureTabsVisible(false);
        if(isPaired){
            showPairing();
            if(pairingStatus!=null) pairingStatus.setText("Desktop disconnected. Choose Connect to start again.");
        }
    }
    private void handleRemoteScreenEnded(String message){
        tearDownWebRTC();
        if(status!=null) status.setText(message);
    }
    private void startWebRTC(Intent permission){
        status.setText("Starting screen capture service…");
        P2PFileTransferManager.initialize(this);
        eglBase=EglBase.create();
        factory=PeerConnectionFactory.builder()
                .setVideoEncoderFactory(new DefaultVideoEncoderFactory(
                        eglBase.getEglBaseContext(),true,true))
                .setVideoDecoderFactory(new DefaultVideoDecoderFactory(eglBase.getEglBaseContext()))
                .createPeerConnectionFactory();
        List<PeerConnection.IceServer> ice=new ArrayList<>();
        ice.add(PeerConnection.IceServer.builder("stun:stun.l.google.com:19302").createIceServer());
        String turnUrl=BuildConfig.TURN_URL.trim();
        if(!turnUrl.isEmpty()){
            PeerConnection.IceServer.Builder turn=PeerConnection.IceServer.builder(turnUrl);
            if(!BuildConfig.TURN_USERNAME.isEmpty()) turn.setUsername(BuildConfig.TURN_USERNAME);
            if(!BuildConfig.TURN_CREDENTIAL.isEmpty()) turn.setPassword(BuildConfig.TURN_CREDENTIAL);
            ice.add(turn.createIceServer());
        }
        PeerConnection.RTCConfiguration cfg=new PeerConnection.RTCConfiguration(ice); cfg.sdpSemantics=PeerConnection.SdpSemantics.UNIFIED_PLAN;
        cfg.continualGatheringPolicy=PeerConnection.ContinualGatheringPolicy.GATHER_CONTINUALLY;
        remoteDescriptionSet=false;
        pendingIceCandidates.clear();
        pendingLocalIceCandidates.clear();
        sentIceCandidateCount=0;
        receivedIceCandidateCount=0;
        generatedIceCandidateCount=0;
        iceConnectionState=PeerConnection.IceConnectionState.NEW;
        iceGatheringState=PeerConnection.IceGatheringState.NEW;
        localAnswerSet=false;
        localAnswerHasIceCredentials=false;
        peer=factory.createPeerConnection(cfg,new PeerConnection.Observer(){
            public void onIceCandidate(IceCandidate c){
                generatedIceCandidateCount++;
                updateIceDiagnostics();
                sendIceCandidate(c);
            }
            public void onDataChannel(DataChannel dc){ dataChannel=dc; setupDataChannel(dc); }
            public void onConnectionChange(PeerConnection.PeerConnectionState s){ runOnUiThread(()->status.setText("WebRTC: "+s)); }
            public void onAddStream(MediaStream s){} public void onRemoveStream(MediaStream s){} public void onSignalingChange(PeerConnection.SignalingState s){}
            public void onIceConnectionChange(PeerConnection.IceConnectionState s){
                iceConnectionState=s;
                updateIceDiagnostics();
            }
            public void onIceConnectionReceivingChange(boolean b){}
            public void onIceGatheringChange(PeerConnection.IceGatheringState s){
                iceGatheringState=s;
                updateIceDiagnostics();
            }
            public void onIceCandidatesRemoved(IceCandidate[] c){} public void onRenegotiationNeeded(){} public void onAddTrack(RtpReceiver r,MediaStream[] s){}
        });
        videoSource=factory.createVideoSource(true);
        capturePermissionData=permission;
        Intent serviceIntent=new Intent(this,ScreenCaptureService.class);
        try{
            status.setText("Starting screen capture service…");
            ContextCompat.startForegroundService(this,serviceIntent);
            if(!bindService(serviceIntent,captureServiceConnection,BIND_AUTO_CREATE)){
                throw new IllegalStateException("Could not bind to the screen capture service.");
            }
            mainHandler.postDelayed(captureServiceBindTimeout,CAPTURE_SERVICE_BIND_TIMEOUT_MS);
        }catch(RuntimeException e){
            capturePermissionData=null;
            status.setText("Could not start screen sharing: "+e.getMessage());
            stopService(serviceIntent);
            tearDownWebRTC();
        }
    }
    private void continueScreenCapture(Intent permission){
        try{
            status.setText("Capture service ready. Starting screen capture…");
            captureService.startCapture(permission,videoSource,eglBase.getEglBaseContext(),
                    ()->status.setText("Screen capture stopped."));
            status.setText("Screen capture running. Connecting to Windows…");
        }catch(RuntimeException e){
            status.setText("Screen capture failed: "+e.getMessage());
            tearDownWebRTC();
            return;
        }
        screenAudioCapture=new ScreenAudioCapture(frame -> mainHandler.post(() -> sendAudioFrame(frame)));
        if(!screenAudioCapture.start(captureService.getMediaProjection())){
            screenAudioCapture.stop();
            screenAudioCapture=null;
        }
        videoTrack=factory.createVideoTrack("syncsphere-screen",videoSource);
        RtpSender videoSender=peer.addTrack(videoTrack,new ArrayList<>(Collections.singletonList("syncsphere")));
        RtpParameters senderParameters=videoSender.getParameters();
        senderParameters.degradationPreference=RtpParameters.DegradationPreference.MAINTAIN_RESOLUTION;
        for(RtpParameters.Encoding encoding:senderParameters.encodings){
            encoding.maxBitrateBps=4_000_000;
            encoding.maxFramerate=30;
        }
        if(!videoSender.setParameters(senderParameters)){
            status.setText("Screen sharing started, but video quality tuning was not accepted.");
        }
        String ws=serverInput.getText().toString().trim();
        status.setText("Screen capture running. Connecting signaling…");
        signalingSocket=new NativeWebSocketClient(ws,fileAccessToken,new NativeWebSocketClient.Listener(){
            public void onConnected(){
                signalingSocket.subscribe("/topic/signal/"+sessionId);
                runOnUiThread(()->status.setText("Signaling connected. Waiting for the Windows session…"));
                try{
                    flushPendingLocalIceCandidates();
                    sendSignal("ANDROID_READY",new JSONObject());
                }
                catch(Exception e){ runOnUiThread(()->status.setText("Could not announce Android session: "+e.getMessage())); }
            }
            public void onMessage(String destination,JSONObject m){
                if(deviceId.equals(m.optString("senderId"))) return;
                String type=m.optString("type");
                if(type.equals("SESSION_END")){
                    boolean unpaired=false;
                    try{
                        unpaired="UNPAIRED".equals(new JSONObject(m.optString("payload","{}")).optString("reason"));
                    }catch(Exception error){
                        runOnUiThread(()->status.setText("Could not read the remote-session end message."));
                    }
                    if(unpaired) runOnUiThread(()->handlePairingRevoked("This phone was unpaired from the desktop."));
                    else runOnUiThread(()->handleRemoteScreenEnded("Remote access stopped by the desktop."));
                    return;
                }
                if(type.equals("OFFER")) runOnUiThread(()->status.setText("Windows session found. Negotiating video…"));
                handleSignal(type,m.optString("payload"));
            }
            public void onError(String e){
                if(signalingSocket!=null) runOnUiThread(()->status.setText("Signaling error: "+e));
            }
        }); signalingSocket.connect();
    }
    private void sendIceCandidate(IceCandidate candidate){
        NativeWebSocketClient currentSocket=signalingSocket;
        if(currentSocket==null || !currentSocket.isConnected()){
            pendingLocalIceCandidates.add(candidate);
            return;
        }
        try{
            sendSignal("ICE",new JSONObject()
                    .put("sdpMid",candidate.sdpMid)
                    .put("sdpMLineIndex",candidate.sdpMLineIndex)
                    .put("candidate",candidate.sdp));
            sentIceCandidateCount++;
            updateIceDiagnostics();
        }catch(Exception e){
            pendingLocalIceCandidates.add(candidate);
            runOnUiThread(()->status.setText("Could not send ICE candidate: "+e.getMessage()));
        }
    }
    private void sendSignal(String type,JSONObject payload) throws Exception {
        NativeWebSocketClient currentSocket=signalingSocket;
        if(currentSocket==null || !currentSocket.isConnected()){
            throw new IllegalStateException("The signaling connection is not ready.");
        }
        JSONObject message=new JSONObject()
                .put("sessionId",sessionId)
                .put("senderId",deviceId)
                .put("type",type)
                .put("payload",payload.toString());
        if(!currentSocket.send("/app/signal",message)){
            throw new IllegalStateException("The signaling connection could not send the message.");
        }
    }
    private void updateIceDiagnostics(){
        runOnUiThread(()->status.setText("WebRTC ICE: "+iceConnectionState
                +" | local answer "+(localAnswerSet
                        ?(localAnswerHasIceCredentials?"set with ICE credentials":"set without ICE credentials")
                        :"not set")
                +" | gathering "+iceGatheringState
                +" | generated "+generatedIceCandidateCount
                +" / sent "+sentIceCandidateCount
                +" / received "+receivedIceCandidateCount+" candidates"));
    }
    private void flushPendingLocalIceCandidates(){
        IceCandidate candidate;
        while((candidate=pendingLocalIceCandidates.poll())!=null){
            sendIceCandidate(candidate);
        }
    }
    private void handleSignal(String type,String payload){
        try{ JSONObject p=new JSONObject(payload);
            if(type.equals("OFFER")){ peer.setRemoteDescription(new SimpleSdpObserver(){
                public void onSetSuccess(){
                    remoteDescriptionSet=true;
                    applyPendingIceCandidates();
                    createAnswer();
                }
                public void onSetFailure(String error){ runOnUiThread(()->status.setText("Could not apply Windows offer: "+error)); }
            },new SessionDescription(SessionDescription.Type.OFFER,p.getString("sdp"))); }
            else if(type.equals("ANSWER")){ peer.setRemoteDescription(new SimpleSdpObserver(){
                public void onSetSuccess(){ remoteDescriptionSet=true; applyPendingIceCandidates(); }
                public void onSetFailure(String error){ runOnUiThread(()->status.setText("Could not apply Windows answer: "+error)); }
            },new SessionDescription(SessionDescription.Type.ANSWER,p.getString("sdp"))); }
            else if(type.equals("ICE")){
                IceCandidate candidate=new IceCandidate(p.optString("sdpMid"),p.optInt("sdpMLineIndex"),p.optString("candidate"));
                receivedIceCandidateCount++;
                updateIceDiagnostics();
                if(remoteDescriptionSet) addIceCandidate(candidate);
                else pendingIceCandidates.add(candidate);
            }
        }catch(Exception e){runOnUiThread(()->status.setText("Signal error: "+e.getMessage()));}
    }
    private void applyPendingIceCandidates(){
        for(IceCandidate candidate:pendingIceCandidates) addIceCandidate(candidate);
        pendingIceCandidates.clear();
    }
    private void addIceCandidate(IceCandidate candidate){
        if(peer!=null && !peer.addIceCandidate(candidate)){
            runOnUiThread(()->status.setText("WebRTC could not add a network candidate."));
        }
    }
    private void createAnswer(){
        peer.createAnswer(new SimpleSdpObserver(){
            @Override public void onCreateSuccess(SessionDescription s){
                peer.setLocalDescription(new SimpleSdpObserver(){
                    @Override public void onSetSuccess(){
                        localAnswerSet=true;
                        localAnswerHasIceCredentials=s.description.contains("a=ice-ufrag:")
                                && s.description.contains("a=ice-pwd:");
                        updateIceDiagnostics();
                        try{
                            sendSignal("ANSWER",new JSONObject().put("type","answer").put("sdp",s.description));
                        }catch(Exception e){ runOnUiThread(()->status.setText("Could not send WebRTC answer: "+e.getMessage())); }
                    }
                    @Override public void onSetFailure(String error){ runOnUiThread(()->status.setText("Could not set Android WebRTC answer: "+error)); }
                },s);
            }
            @Override public void onCreateFailure(String error){ runOnUiThread(()->status.setText("Could not create Android WebRTC answer: "+error)); }
        },new MediaConstraints());
    }
    private void setupDataChannel(DataChannel dc){
        dc.registerObserver(new DataChannel.Observer(){
            public void onBufferedAmountChange(long amount){}
            public void onStateChange(){}
            public void onMessage(DataChannel.Buffer buffer){
                try{
                    String text=java.nio.charset.StandardCharsets.UTF_8.decode(buffer.data).toString();
                    JSONObject message=new JSONObject(text);
                    String type=message.optString("type");
                    if(type.equals("SESSION_END")){
                        runOnUiThread(()->handleRemoteScreenEnded("Remote access stopped by the desktop."));
                    }else if(type.equals("INPUT")){
                        if(allowRemoteControl) RemoteAccessibilityService.dispatch(message.optJSONObject("event"));
                    }else if(type.equals("TOUCH")){
                        if(allowRemoteControl){
                            JSONObject tap=new JSONObject().put("t","tap")
                                    .put("x",message.optDouble("x",Double.NaN))
                                    .put("y",message.optDouble("y",Double.NaN));
                            RemoteAccessibilityService.dispatch(tap);
                        }
                    }else if(type.equals("CLIPBOARD")){
                        setClipboard(message.optString("text"));
                    }else if(type.equals("CLIPBOARD_REQUEST")){
                        sendClipboard();
                    }
                }catch(Exception ignored){}
            }
        });
    }
    private void sendClipboard(){ try{if(clipboard.hasPrimaryClip()) sendData(new JSONObject().put("type","CLIPBOARD").put("text",clipboard.getPrimaryClip().getItemAt(0).coerceToText(this).toString()));}catch(Exception ignored){} }
    private void setClipboard(String text){ suppressClipboard=true; clipboard.setPrimaryClip(ClipData.newPlainText("SyncSphere",text)); new Handler().postDelayed(()->suppressClipboard=false,500); }
    private void sendAudioFrame(byte[] frame){
        DataChannel currentChannel=dataChannel;
        if(currentChannel==null || currentChannel.state()!=DataChannel.State.OPEN || frame==null) return;
        if(currentChannel.bufferedAmount()>1_000_000) return;
        currentChannel.send(new DataChannel.Buffer(java.nio.ByteBuffer.wrap(frame),true));
    }
    private void sendData(JSONObject m){if(dataChannel!=null && dataChannel.state()==DataChannel.State.OPEN){byte[] bytes=m.toString().getBytes(java.nio.charset.StandardCharsets.UTF_8);dataChannel.send(new DataChannel.Buffer(java.nio.ByteBuffer.wrap(bytes),false));}}
    private void tearDownWebRTC(){
        mainHandler.removeCallbacks(captureServiceBindTimeout);
        if(screenAudioCapture!=null){screenAudioCapture.stop();screenAudioCapture=null;}
        if(signalingSocket!=null){signalingSocket.close();signalingSocket=null;}
        if(peer!=null){peer.close();peer=null;}
        remoteDescriptionSet=false;
        pendingIceCandidates.clear();
        pendingLocalIceCandidates.clear();
        if(captureServiceBound){
            captureService.stopCapture();
            unbindService(captureServiceConnection);
            captureServiceBound=false;
            captureService=null;
        }else{
            stopService(new Intent(this,ScreenCaptureService.class));
            capturePermissionData=null;
        }
        if(videoTrack!=null){videoTrack.dispose();videoTrack=null;}
        if(videoSource!=null){videoSource.dispose();videoSource=null;}
        if(factory!=null){factory.dispose();factory=null;}
        if(eglBase!=null){eglBase.release();eglBase=null;}
        if(disconnectButton!=null) disconnectButton.setEnabled(false);
        if(startButton!=null) startButton.setEnabled(true);
    }
    @Override protected void onActivityResult(int req,int result,Intent data){
        if(req==FILE_PICK_REQUEST){
            if(result==RESULT_OK&&data!=null){
                ArrayList<Uri> selected=new ArrayList<>();
                if(data.getClipData()!=null){
                    for(int i=0;i<data.getClipData().getItemCount();i++)selected.add(data.getClipData().getItemAt(i).getUri());
                }else if(data.getData()!=null)selected.add(data.getData());
                if(!selected.isEmpty()){
                    pendingFileUris.addAll(selected);
                    if(!directTransferBusy)sendNextQueuedFile();
                    else if(fileStatus!=null)fileStatus.setText(pendingFileUris.size()+" file(s) queued.");
                }
            }
            return;
        }
        if(req==QR_SCAN_REQUEST){
            IntentResult scan=new IntentIntegrator(this).parseActivityResult(result,data);
            if(scan!=null){
                if(scan.getContents()!=null) handlePairingQr(scan.getContents());
                else if(pairingStatus!=null) pairingStatus.setText("QR scan cancelled.");
            }
            return;
        }
        super.onActivityResult(req,result,data);
        if(req==CAPTURE_REQUEST && result==RESULT_OK && data!=null && !captureRequestCancelled){ startWebRTC(data); }
        else if(req==CAPTURE_REQUEST && status!=null && !captureRequestCancelled){ status.setText("Screen capture permission was not granted."); }
        if(req==CAPTURE_REQUEST) captureRequestCancelled=false;
    }
    @Override protected void onDestroy(){
        if(isPaired && !appPairingServer.isEmpty() && !fileAccessToken.isEmpty()){
            if(!activeDesktopId.isEmpty()){
                fileService.disconnectDesktopInstallation(appPairingServer,fileAccessToken,activeDesktopId,
                        new AndroidFileService.ResultCallback(){
                            @Override public void onSuccess(String response) { }
                            @Override public void onError(String error) { }
                            @Override public void onUnauthorized(String error) { }
                        });
            }else if(!outgoingConnectionRequestId.isEmpty()){
                fileService.disconnectDesktop(appPairingServer,fileAccessToken,pairingDeviceId,outgoingConnectionRequestId);
            }
        }
        unregisterReceiver(pairingEventReceiver);
        if(clipboxClient!=null){clipboxClient.close();clipboxClient=null;}
        if(outgoingFileTransfers!=null){outgoingFileTransfers.close();outgoingFileTransfers=null;}
        if(deviceRegistered)updateDevicePresence(false);
        tearDownWebRTC();
        super.onDestroy();
    }
    static class SimpleSdpObserver implements SdpObserver { public void onCreateSuccess(SessionDescription s){} public void onSetSuccess(){} public void onCreateFailure(String s){} public void onSetFailure(String s){} }
}
