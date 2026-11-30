package ru.autonatoke.evdial;
import android.app.*;
import android.content.*;
import android.telecom.*;
import java.util.ArrayList;
import java.util.List;
import android.os.Build;
import android.os.Handler;
import android.os.Looper;
import android.os.OutcomeReceiver;
public class MobileCalls extends InCallService {
 static MobileCalls live;
 CallNotice ringNotice;
 private static final int ONGOING = 19;
 final ArrayList<Call> calls=new ArrayList<>();
 Runnable changed;
 private final ArrayList<CallEndpoint> endpoints = new ArrayList<>();
 private CallEndpoint reportedEndpoint, lastBluetoothEndpoint;
 private CallAudioState reportedAudio;
 private Boolean reportedMute;
 private boolean legacyBluetooth, modernEndpointsKnown;
 private long audioRevision;
 static final class AudioChoice {
  final String key,label;
  final int legacy;
  final CallEndpoint endpoint;
  AudioChoice(String key,String label,int legacy,CallEndpoint endpoint){
   this.key=key;this.label=label;this.legacy=legacy;this.endpoint=endpoint;
  }
 }
 final Call.Callback monitor=new Call.Callback(){
  @Override public void onStateChanged(Call call,int state){render();}
  @Override public void onDetailsChanged(Call call,Call.Details d){render();}
 };
 @Override public void onCreate(){super.onCreate();ringNotice=new CallNotice(this,MobileScreen.class,CallNotice.SIM);}
 public void onCallAdded(Call c){super.onCallAdded(c);live=this;calls.add(c);c.registerCallback(monitor);render();if(c.getState()!=Call.STATE_RINGING)startActivity(new Intent(this,MobileScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));}
 public void onCallRemoved(Call c){c.unregisterCallback(monitor);calls.remove(c);audioRevision++;if(calls.isEmpty()){lastBluetoothEndpoint=null;legacyBluetooth=false;}render();super.onCallRemoved(c);}
 public void onCallAudioStateChanged(CallAudioState s){
  reportedAudio=s;
  if(s!=null){
   reportedMute=s.isMuted();
   if(Build.VERSION.SDK_INT<34 || !modernEndpointsKnown){
    boolean available=(s.getSupportedRouteMask()&CallAudioState.ROUTE_BLUETOOTH)!=0;
    boolean lost=legacyBluetooth&&!available;
    if(!available || (s.getRoute()!=CallAudioState.ROUTE_SPEAKER && s.getRoute()!=CallAudioState.ROUTE_BLUETOOTH))
     legacyBluetooth=false;
    else if(s.getRoute()==CallAudioState.ROUTE_BLUETOOTH)legacyBluetooth=true;
    if(lost)fallbackToEarpiece();
   }
  }
  audioChanged();
 }
 public void onCallEndpointChanged(CallEndpoint endpoint){
  if(android.os.Build.VERSION.SDK_INT>=34){
   reportedEndpoint=endpoint;
   if(endpoint!=null&&endpoint.getEndpointType()==CallEndpoint.TYPE_BLUETOOTH)lastBluetoothEndpoint=endpoint;
   else if(endpoint!=null && endpoint.getEndpointType()!=CallEndpoint.TYPE_SPEAKER)lastBluetoothEndpoint=null;
   audioChanged();
  }
 }
 @Override public void onAvailableCallEndpointsChanged(List<CallEndpoint> available) {
  modernEndpointsKnown=true;
  endpoints.clear();endpoints.addAll(available);
  CallEndpoint selected=lastBluetoothEndpoint;
  lastBluetoothEndpoint=null;
  CallEndpoint current=actualEndpoint();
  if(current!=null&&current.getEndpointType()==CallEndpoint.TYPE_BLUETOOTH)
   for(CallEndpoint e:endpoints)if(e.getIdentifier().equals(current.getIdentifier()))lastBluetoothEndpoint=e;
  if(selected!=null && endpoints.stream().noneMatch(e->e.getIdentifier().equals(selected.getIdentifier()))
     && (current==null || current.getEndpointType()==CallEndpoint.TYPE_SPEAKER
         || current.getIdentifier().equals(selected.getIdentifier()))) fallbackToEarpiece();
  audioChanged();
 }
 @Override public void onMuteStateChanged(boolean muted) {
  reportedMute=muted;
  if(changed!=null)changed.run();
 }

 static boolean audioControlsAllowed(int state) {
  return state==Call.STATE_NEW || state==Call.STATE_SELECT_PHONE_ACCOUNT ||
    state==Call.STATE_CONNECTING || state==Call.STATE_DIALING || state==Call.STATE_ACTIVE;
 }
 boolean canControlAudio(Call call) {
  return live==this && call!=null && current()==call && audioControlsAllowed(call.getState());
 }
 private CallAudioState audioState() {
  CallAudioState current=getCallAudioState();return current!=null?current:reportedAudio;
 }
 private CallEndpoint actualEndpoint(){
  return Build.VERSION.SDK_INT>=34?(reportedEndpoint!=null?reportedEndpoint:getCurrentCallEndpoint()):null;
 }

 private static String routeLabel(int route){
  switch(route){
   case CallAudioState.ROUTE_EARPIECE: return "У уха";
   case CallAudioState.ROUTE_SPEAKER: return "Громкая связь";
   case CallAudioState.ROUTE_BLUETOOTH: return "Bluetooth";
   case CallAudioState.ROUTE_WIRED_HEADSET: return "Проводная гарнитура";
   default: return "Системный звук";
  }
 }
 @android.annotation.TargetApi(34)
 private static AudioChoice modernChoice(CallEndpoint endpoint){
  int route;
  switch(endpoint.getEndpointType()){
   case CallEndpoint.TYPE_EARPIECE: route=CallAudioState.ROUTE_EARPIECE;break;
   case CallEndpoint.TYPE_SPEAKER: route=CallAudioState.ROUTE_SPEAKER;break;
   case CallEndpoint.TYPE_BLUETOOTH: route=CallAudioState.ROUTE_BLUETOOTH;break;
   case CallEndpoint.TYPE_WIRED_HEADSET: route=CallAudioState.ROUTE_WIRED_HEADSET;break;
   default: route=0;
  }
  String label=routeLabel(route);
  if(route==CallAudioState.ROUTE_BLUETOOTH&&!endpoint.getEndpointName().toString().trim().isEmpty())
   label+=" · "+endpoint.getEndpointName();
  return new AudioChoice(endpoint.getIdentifier().toString(),label,route,endpoint);
 }
 List<AudioChoice> audioChoices(){
  List<AudioChoice> choices=new ArrayList<>();
  if(Build.VERSION.SDK_INT>=34&&modernEndpointsKnown){
   for(CallEndpoint e:endpoints)choices.add(modernChoice(e));
  }else{
   CallAudioState state=audioState();
   if(state!=null)for(int route:new int[]{CallAudioState.ROUTE_EARPIECE,CallAudioState.ROUTE_SPEAKER,
      CallAudioState.ROUTE_BLUETOOTH,CallAudioState.ROUTE_WIRED_HEADSET})
    if((state.getSupportedRouteMask()&route)!=0)choices.add(new AudioChoice(""+route,routeLabel(route),route,null));
  }
  return choices;
 }
 AudioChoice currentAudio(){
  CallEndpoint e=actualEndpoint();
  if(e!=null)return modernChoice(e);
  CallAudioState a=audioState();
  if(a==null)return null;
  int route=a.getRoute();
  return new AudioChoice(""+route,routeLabel(route),route,null);
 }
 boolean muteKnown() { return reportedMute!=null || audioState()!=null; }
 boolean audioMuted() { CallAudioState a=audioState();return reportedMute!=null?reportedMute:a!=null&&a.isMuted(); }
 private void audioChanged() {
  updateProximity(audioState());
  if(changed!=null)changed.run();
 }
 private void fallbackToEarpiece(){
  Call call=current();
  if(call==null||call.getState()!=Call.STATE_ACTIVE)return;
  for(AudioChoice c:audioChoices())if(c.legacy==CallAudioState.ROUTE_EARPIECE){selectAudio(call,c.key,false);return;}
 }
 void selectAudio(Call call,String key){selectAudio(call,key,true);}
 private void selectAudio(Call call,String key,boolean showError){
  if(!canControlAudio(call))return;
  long revision=++audioRevision;
  AudioChoice route=null;
  for(AudioChoice c:audioChoices())if(c.key.equals(key)){route=c;break;}
  if(route==null){if(showError)audioError(call,revision);return;}
  try{
   if(route.legacy==CallAudioState.ROUTE_SPEAKER){lastBluetoothEndpoint=null;legacyBluetooth=false;}
   if(Build.VERSION.SDK_INT>=34 && route.endpoint!=null){
    requestCallEndpointChange(route.endpoint,getMainExecutor(),new OutcomeReceiver<Void,CallEndpointException>(){
     public void onResult(Void ignored){} // The displayed state comes only from Android's route callback.
     public void onError(CallEndpointException error){if(showError)audioError(call,revision);}
    });
   }else{
    setAudioRoute(route.legacy);
    if(showError)new Handler(Looper.getMainLooper()).postDelayed(()->{
     AudioChoice actual=currentAudio();
     if(actual==null||!actual.key.equals(key))audioError(call,revision);
    },1500);
   }
  }catch(IllegalArgumentException|IllegalStateException|SecurityException unavailable){if(showError)audioError(call,revision);}
 }
 private void audioError(Call call,long revision){
  if(revision==audioRevision&&canControlAudio(call))
   android.widget.Toast.makeText(this,"Не удалось переключить звук",android.widget.Toast.LENGTH_SHORT).show();
 }
 public void onBringToForeground(boolean keypad){startActivity(new Intent(this,MobileScreen.class).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK|Intent.FLAG_ACTIVITY_SINGLE_TOP));}
 Call current(){for(Call c:calls)if(c.getState()==Call.STATE_RINGING)return c;for(Call c:calls)if(c.getState()!=Call.STATE_HOLDING&&c.getState()!=Call.STATE_DISCONNECTED)return c;return calls.isEmpty()?null:calls.get(0);}
 static String number(Call c){return c.getDetails().getHandlePresentation()!=TelecomManager.PRESENTATION_ALLOWED||c.getDetails().getHandle()==null?"Номер скрыт":c.getDetails().getHandle().getSchemeSpecificPart();}
 private void updateProximity(CallAudioState audio){
  boolean earpiece=audio!=null && audio.getRoute()==CallAudioState.ROUTE_EARPIECE;
  if(android.os.Build.VERSION.SDK_INT>=34){
   CallEndpoint endpoint=getCurrentCallEndpoint();
   if(endpoint!=null)earpiece=endpoint.getEndpointType()==CallEndpoint.TYPE_EARPIECE;
  }
  applyProximity(earpiece);
 }
 private void applyProximity(boolean earpiece){
  boolean talking=false;
  for(Call call:calls){
   int state=call.getState();
   if(state==Call.STATE_ACTIVE || state==Call.STATE_DIALING || state==Call.STATE_CONNECTING){talking=true;break;}
  }
  ((Phone)getApplication()).proximity.cellular(talking && earpiece);
 }
 void render(){
  updateProximity(audioState());
  NotificationManager m=getSystemService(NotificationManager.class);Call c=current();
  if(c!=null&&c.getState()==Call.STATE_RINGING){
   m.cancel(ONGOING);
   Call.Details d=c.getDetails();
   String name=null;
   if(d.getHandlePresentation()==TelecomManager.PRESENTATION_ALLOWED){
    if(android.os.Build.VERSION.SDK_INT>=30)name=d.getContactDisplayName();
    if(name==null&&d.getCallerDisplayNamePresentation()==TelecomManager.PRESENTATION_ALLOWED)name=d.getCallerDisplayName();
   }
   ringNotice.show(c,number(c),name);
  }else{
   ringNotice.clear();
   if(c==null||c.getState()==Call.STATE_DISCONNECTED)m.cancel(ONGOING);
   else {m.createNotificationChannel(new NotificationChannel("simcall","Разговор по SIM",NotificationManager.IMPORTANCE_LOW));m.notify(ONGOING,new Notification.Builder(this,"simcall").setSmallIcon(android.R.drawable.sym_action_call).setContentTitle(Directory.name(this,number(c))).setContentText("Вызов по SIM").setContentIntent(CallNotice.open(this,MobileScreen.class,ONGOING)).setOngoing(true).build());}
  }
  if(changed!=null)changed.run();
 }
 public void onDestroy(){audioRevision++;((Phone)getApplication()).proximity.cellular(false);ringNotice.clear();getSystemService(NotificationManager.class).cancel(ONGOING);live=null;if(changed!=null)changed.run();super.onDestroy();}
}
