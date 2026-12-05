package io.github.watchlink.xposed;

import org.junit.*;import static org.junit.Assert.*;
import com.android.tools.smali.dexlib2.dexbacked.DexBackedDexFile;
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction;
import com.android.tools.smali.dexlib2.iface.reference.StringReference;
import java.io.*;import java.nio.file.*;import java.nio.charset.StandardCharsets;import java.util.*;import java.util.zip.ZipFile;
import io.github.watchlink.healthsync.*;

/** Opt-in offline validation of actual APK strings and every affected compiled Room query. */
public class HealthSyncContractsTest {
 @Test public void nativeDeviceControllerAndItemContractsHaveUniqueShapes()throws Exception {
  String apk=System.getenv("WATCHLINK_OHEALTH_APK");Assume.assumeTrue(apk!=null);
  Map<String,com.android.tools.smali.dexlib2.iface.ClassDef> classes=new HashMap<>();
  try(var zip=new ZipFile(apk)){var es=zip.entries();while(es.hasMoreElements()){var e=es.nextElement();if(!e.getName().matches("classes(?:[0-9]+)?\\.dex"))continue;
   try(var in=new BufferedInputStream(zip.getInputStream(e))){for(var c:DexBackedDexFile.fromInputStream(null,in).getClasses())classes.put(c.getType(),c);}
  }}
  var provider=classes.get("Lcom/heytap/health/core/provider/SportHealthProvider;");assertNotNull(provider);
  assertTrue("Native open data paths",strings(provider).containsAll(Set.of("self/sport","assistantScreen/sport",
    "open/sportData","brenno/sport","open/weeklySteps","open/stepDetail","open/stepCheckin",
    "open/heartRate","open/heartRateStat","open/sleepData","open/sleepGrad",
    "open/physicalMental","open/physicalMentalStat","open/sportRecord")));
  var observers=classes.values().stream().filter(c->{var s=strings(c);return s.contains("StepDataObserverManager")
    &&s.contains("content://com.heytap.health.sporthealthprovider/self/sport");}).toList();
  assertEquals("Shared desktop/seedling content observer",1,observers.size());
  var sportsReceiver=classes.get("Lcom/health/health_seedlingcard/adapter/SportsRecordAdapter$healthDataRefreshReceiver$1;");
  assertNotNull(sportsReceiver);assertTrue(strings(sportsReceiver).containsAll(Set.of("com.heytap.health.action_data_refresh","refresh_type")));
  var seedReceiver=classes.get("Lcom/health/health_seedlingcard/receiver/HealthSeedCardReceiver;");
  assertNotNull(seedReceiver);assertTrue(strings(seedReceiver).contains("com.heytap.health.sleep.ACTION_SLEEP_STAT_REFRESH"));
  String proto="Lcom/heytap/health/protocol/fitness/FitnessProtoV2$";
  Map<String,List<String>> vectors=Map.of("SportRecordGpsData",List.of("Timestamp","Latitude","Longitude","State","Speed"),
    "SportRecordDetailData",List.of("Timestamp","HeartRate","Frequency","Elevation","Pace"),
    "RecoveryHeartRateData",List.of("Timestamp","HeartRateValue"),"SegmentData",List.of("SegType","Duration","Distance","Pace"));
  for(var entry:vectors.entrySet()){
    var builder=classes.get(proto+entry.getKey()+"$Builder;");assertNotNull(entry.getKey(),builder);
    for(String column:entry.getValue()){int found=0;for(var m:builder.getMethods())if(m.getName().equals("addAll"+column)&&m.getParameterTypes().equals(List.of("Ljava/lang/Iterable;")))found++;assertEquals(entry.getKey()+"."+column,1,found);}
  }
  var tracker=classes.get("Landroidx/room/InvalidationTracker;");assertNotNull(tracker);
  assertEquals(1,shape(tracker,"V",List.of("Ljava/util/Set;")).stream().filter(m->m.getName().startsWith("notifyObserversByTableNames")).count());
  var controller=classes.get("Lcom/heytap/health/device/tab/controller/DeviceTabAdapterController;");assertNotNull(controller);
  String info="Lcom/heytap/health/devicemanager/processor/bean/UserDeviceInfo;";
  assertEquals(1,shape(controller,info,List.of()).size());assertEquals(1,shape(controller,"Z",List.of(info)).size());assertEquals(1,shape(controller,"V",List.of(info,"Ljava/lang/String;")).size());
  long mutableStrings=0,sets=0;for(var f:controller.getFields()){if(f.getType().equals("Ljava/lang/String;")&&(f.getAccessFlags()&(8|16))==0)mutableStrings++;if(f.getType().equals("Lcom/heytap/health/devicemanager/lock/LockSortTreeSet;"))sets++;}assertEquals(1,mutableStrings);assertEquals(1,sets);
  var symbols=OHealthSymbolResolver.resolve(null,apk);int items=0;
  var base=classes.get("L"+symbols.get("HomeBaseCard").replace('.','/')+";");assertNotNull(base);
  var bind=shape(base,"V",List.of("Landroidx/recyclerview/widget/RecyclerView$ViewHolder;","I","Landroid/content/Context;"));
  assertEquals(1,bind.size());assertEquals(symbols.get("HomeBaseCardBind"),bind.get(0).getName());
  var refresh=shape(base,"V",List.of()).stream().filter(m->(m.getAccessFlags()&(1|1024))==(1|1024)).toList();
  assertEquals(1,refresh.size());assertEquals(symbols.get("HomeBaseCardRefresh"),refresh.get(0).getName());
  int activityFields=0;for(var f:base.getFields())if((f.getAccessFlags()&8)==0&&f.getType().equals("Landroidx/fragment/app/FragmentActivity;"))activityFields++;
  assertTrue(activityFields>0);
  for(String key:List.of("WristTemperatureCard","HRVCard"))assertEquals(base.getType(),classes.get("L"+symbols.get(key).replace('.','/')+";").getSuperclass());
  Set<String> expectedCards=new TreeSet<>();for(var c:classes.values())if(c.getType().startsWith("Lcom/heytap/health/main/card/")&&!c.getType().contains("$")&&(c.getAccessFlags()&1024)==0&&base.getType().equals(c.getSuperclass()))expectedCards.add(c.getType().substring(1,c.getType().length()-1).replace('/','.'));
  assertTrue(expectedCards.size()>=10);assertEquals(String.join(";",expectedCards),symbols.get("HomeCardClasses"));
  var heart=classes.get("Lcom/heytap/databaseengine/model/HeartRate;");assertNotNull(heart);
  assertEquals(1,shape(heart,"V",List.of("Ljava/lang/Integer;")).stream().filter(m->m.getName().equals("setReliability")).count());
  Map<String,List<String>> heartColumns=Map.of("DBHeartRate",List.of("ssoid","device_unique_id","data_created_timestamp","heart_rate_type","heart_rate_value","reliability","display","sync_status","updated"),
    "DBHeartRateDataStatTable",List.of("_id","ssoid","date","metadata","rest_hr","walk_avg_hr","sleep_base_hr","sync_status","updated"));
  Map<String,Set<String>> heartSchemas=new HashMap<>();
  for(var c:classes.values())for(var m:c.getMethods())if(m.getImplementation()!=null)for(var ins:m.getImplementation().getInstructions())if(ins instanceof ReferenceInstruction ref&&ref.getReference() instanceof StringReference str)
    for(String table:heartColumns.keySet())if(str.getString().startsWith("CREATE TABLE IF NOT EXISTS `"+table+"`"))heartSchemas.computeIfAbsent(table,k->new HashSet<>()).add(str.getString());
  for(var entry:heartColumns.entrySet()) {assertEquals(entry.getKey(),1,heartSchemas.get(entry.getKey()).size());String sql=heartSchemas.get(entry.getKey()).iterator().next();for(String col:entry.getValue())assertTrue(entry.getKey()+"."+col,sql.contains("`"+col+"`"));}
  var battery=classes.get("L"+symbols.get("DeviceBatteryRenderer").replace('.','/')+";");assertNotNull(battery);
  assertEquals(1,shape(battery,"V",List.of(info,"I")).stream().filter(m->m.getName().equals("<init>")).count());
  String[] content=symbols.get("DeviceBatteryContent").split("#");
  var compose=classes.get("L"+content[0].replace('.','/')+";");
  assertTrue(hasField(compose,content[1],"Landroidx/compose/runtime/MutableState;"));
  assertTrue(hasField(compose,symbols.get("DeviceBatteryAttach").split("#")[1],"Z"));
  assertMethod(classes,compose,"setContent");assertMethod(classes,compose,"disposeComposition");
  var header=classes.get("Lcom/heytap/health/device/tab/itemview/wearable/DeviceInfoItem;");
  Set<String> headerIds=new HashSet<>();boolean shellSize=false;
  for(var m:header.getMethods())if(m.getImplementation()!=null)for(var ins:m.getImplementation().getInstructions()){
   if(ins instanceof ReferenceInstruction ref&&ref.getReference() instanceof com.android.tools.smali.dexlib2.iface.reference.FieldReference f)headerIds.add(f.getName());
   if(ins instanceof com.android.tools.smali.dexlib2.iface.instruction.NarrowLiteralInstruction n&&n.getNarrowLiteral()==Float.floatToIntBits(256f))shellSize=true;
  }
  assertTrue("Native header uses 256dp watch",shellSize);
  assertTrue(headerIds.containsAll(Set.of("iv_device_battery","iv_device_tip_point","view_divider_connect","tv_device_tip_mode","tv_device_tip_battery","watch_view")));

  for(String name:symbols.get("DeviceItems").split(";")){var item=classes.get("L"+name.replace('.','/')+";");if((item.getAccessFlags()&1024)!=0)continue;
   for(String arg:List.of("Ljava/lang/Object;","Landroid/view/View;")){Set<String> names=new HashSet<>();for(var c=item;c!=null;c=classes.get(c.getSuperclass()))for(var m:shape(c,"V",List.of(arg)))if((m.getAccessFlags()&1024)!=0)names.add(m.getName());assertEquals(name+" "+arg,1,names.size());}items++;
  }assertTrue("Only the projected native item classes: "+symbols.get("DeviceItems"),items==OHealthSymbolResolver.DEVICE_TAGS.size());
  for(String tag:OHealthSymbolResolver.DEVICE_TAGS){
   var item=classes.get("L"+symbols.get("DeviceMenu:"+tag).replace('.','/')+";");assertNotNull(tag,item);
   if(tag.equals("DeviceInfoItem"))continue;
   assertNotNull("Native icon for "+tag,symbols.get("DeviceIcon:"+tag));
   boolean layout=false;Set<String> click=new HashSet<>();Set<String> ids=new HashSet<>();
   for(var c=item;c!=null;c=classes.get(c.getSuperclass()))for(var m:c.getMethods()){
    if((m.getAccessFlags()&1024)!=0&&m.getReturnType().equals("V")&&m.getParameterTypes().isEmpty())click.add(m.getName());
    if(m.getImplementation()!=null)for(var ins:m.getImplementation().getInstructions())if(ins instanceof com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction ref&&ref.getReference() instanceof com.android.tools.smali.dexlib2.iface.reference.FieldReference field){
     layout|=field.getName().equals("settings_viewholder_prominent");ids.add(field.getName());
    }
   }
   assertTrue(tag+" native layout",layout);assertEquals(tag+" click callback",1,click.size());
   assertTrue(tag+" native controls",ids.containsAll(Set.of("tv_prominent_vaule","iv_prominent_icon","tv_device_more_right","iv_device_more_point")));
  }
  var preview=classes.get("L"+symbols.get("EcgPreview").replace('.','/')+";");long times=0;
  for(var c=preview;c!=null;c=classes.get(c.getSuperclass()))for(var f:c.getFields())if(f.getType().equals("J")&&(f.getAccessFlags()&8)==0)times++;
  assertEquals("ECG list timestamp contract",1,times);
  var ecg=classes.get("Lcom/heytap/health/core/widget/charts/EcgLineChart;");assertNotNull(ecg);
  assertTrue(hasField(ecg,symbols.get("EcgPreviewBorder"),"Z"));
  for(String method:List.of("setStyle","setIsFullBackgroundEnabled","setEcgGain","getViewPortHandler","setGridLineColor","setAxisLineColor","setMiddleLineColor","setXAxisMinimum","setXAxisMaximum","setYAxisMinimum","setYAxisMaximum"))assertMethod(classes,ecg,method);
  var wrist=classes.get("Lcom/heytap/health/wrist_temperature/view/WristTemperatureChart;");
  for(String method:List.of("getRendererRightYAxis","setRendererRightYAxis","isDrawMarkersEnabled","isHighlightPerDragEnabled","isHighlightPerTapEnabled","getIfIntercept","getMarker","setMarker","getHighlighted","highlightValues","getExtraLeftOffset","getExtraTopOffset","getExtraRightOffset","getExtraBottomOffset","setExtraOffsets","getOnTouchListener","setOnTouchListener","getOnChartGestureListener","setOnChartGestureListener","getTransformer","setOnChartValueSelectedListener","fitScreen"))assertMethod(classes,wrist,method);
  var xAxis=classes.get("Lcom/github/mikephil/charting/components/XAxis;");for(String method:List.of("isAvoidFirstLastClippingEnabled","setAvoidFirstLastClipping"))assertMethod(classes,xAxis,method);
  var animator=classes.get("Lcom/heytap/health/core/widget/charts/animator/CustomChartAnimator;");for(String method:List.of("getPhaseX","setPhaseX","getPhaseY","setPhaseY","makeChartVisible"))assertMethod(classes,animator,method);
  var axis=classes.get("Lcom/github/mikephil/charting/components/YAxis;");for(String method:List.of("getGranularity","isGranularityEnabled","getLabelCount","isForceLabelsEnabled","setLabelCount"))assertMethod(classes,axis,method);
  var viewport=classes.get("Lcom/github/mikephil/charting/utils/ViewPortHandler;");for(String method:List.of("getContentRect","getMatrixTouch","refresh","contentHeight"))assertMethod(classes,viewport,method);
  var layout=classes.get("Landroidx/constraintlayout/widget/ConstraintLayout$LayoutParams;");assertNotNull(layout);
  for(String field:List.of("startToStart","endToEnd","topToTop","topToBottom"))assertTrue(field,hasField(layout,field,"I"));
  assertEquals(1,shape(layout,"V",List.of(layout.getType())).stream().filter(m->m.getName().equals("<init>")).count());
  var touch=classes.get("Lcom/github/mikephil/charting/listener/BarLineChartTouchListener;");assertEquals(1,shape(touch,"V",List.of("Lcom/github/mikephil/charting/charts/BarLineChartBase;","Landroid/graphics/Matrix;","F")).stream().filter(m->m.getName().equals("<init>")).count());

 }
 @Test public void myDevicesPlaceholderIconContractResolvesUniquely()throws Exception {
  String apk=System.getenv("WATCHLINK_MYDEVICES_APK");Assume.assumeTrue(apk!=null);
  var symbols=MyDevicesSymbolResolver.scanApk(apk);assertNotNull(symbols);
  assertTrue(symbols.ready());assertTrue(symbols.placeholderReady());
  String deviceType="Lcom/oplus/mydevices/domain/entities/device/DeviceType;";
  List<String> args=List.of("Ljava/lang/String;",deviceType,"Ljava/lang/Integer;");
  List<String> matches=new ArrayList<>();Set<String> callers=new HashSet<>();boolean typeName=false;
  String target="L"+symbols.placeholderIconClass().replace('.','/')+";";
  try(var zip=new ZipFile(apk)){var es=zip.entries();while(es.hasMoreElements()){var e=es.nextElement();if(!e.getName().matches("classes(?:[0-9]+)?\\.dex"))continue;
   try(var in=new BufferedInputStream(zip.getInputStream(e))){for(var c:DexBackedDexFile.fromInputStream(null,in).getClasses()){
    if(c.getType().equals(deviceType))typeName=shape(c,"Ljava/lang/String;",List.of()).stream().anyMatch(m->m.getName().equals("getTypeName"));
    var candidates=shape(c,"I",args);
    if(candidates.size()==1&&strings(c).containsAll(Set.of("DevicePlaceholderIconHelper","plugin default icon failed: ")))
      matches.add(c.getType()+"#"+candidates.get(0).getName());
    for(var m:c.getMethods())if(m.getImplementation()!=null)for(var ins:m.getImplementation().getInstructions())
     if(ins instanceof ReferenceInstruction ref&&ref.getReference() instanceof com.android.tools.smali.dexlib2.iface.reference.MethodReference call
       &&call.getDefiningClass().equals(target)&&call.getName().equals(symbols.placeholderIconMethod())&&call.getParameterTypes().equals(args))callers.add(c.getType());
   }}
  }}
  assertEquals(List.of(target+"#"+symbols.placeholderIconMethod()),matches);assertTrue(typeName);
  assertTrue("Hidden card editor shares the helper",callers.contains("Lcom/oplus/mydevices/deviceui/edit/HiddenCardsEditFragment;"));
  assertTrue("Home card image loader also calls the helper",callers.size()>=2);
 }
 private static Set<String> strings(com.android.tools.smali.dexlib2.iface.ClassDef c){
  Set<String> out=new HashSet<>();for(var m:c.getMethods())if(m.getImplementation()!=null)for(var ins:m.getImplementation().getInstructions())
   if(ins instanceof ReferenceInstruction ref&&ref.getReference() instanceof StringReference str)out.add(str.getString());
  return out;
 }
 private static boolean hasField(com.android.tools.smali.dexlib2.iface.ClassDef c,String name,String type){for(var f:c.getFields())if(f.getName().equals(name)&&f.getType().equals(type))return true;return false;}
 private static void assertMethod(Map<String,com.android.tools.smali.dexlib2.iface.ClassDef> classes,com.android.tools.smali.dexlib2.iface.ClassDef c,String name){String owner=c.getType();for(var v=c;v!=null;v=classes.get(v.getSuperclass()))for(var m:v.getMethods())if(m.getName().equals(name))return;fail(owner+" missing method "+name);}
 private static List<com.android.tools.smali.dexlib2.iface.Method> shape(com.android.tools.smali.dexlib2.iface.ClassDef c,String result,List<String> args){var out=new ArrayList<com.android.tools.smali.dexlib2.iface.Method>();for(var m:c.getMethods())if((m.getAccessFlags()&8)==0&&m.getReturnType().equals(result)&&m.getParameterTypes().equals(args))out.add(m);return out;}
 @Test public void huaweiReaderAndCodecAnchorsAreUnambiguous()throws Exception {
  String apk=System.getenv("WATCHLINK_HUAWEI_APK");Assume.assumeTrue(apk!=null);
  var cache=new ApkSymbolCache(new ClockSymbolResolverTest.MemoryPrefs());var symbols=HealthSymbolResolver.resolve(null,cache,apk);assertNotNull(symbols);assertTrue(symbols.completeSdk());
  Set<String> sequenceReaders=new HashSet<>(),gzipReaders=new HashSet<>();boolean motionPath=false;
  try(var zip=new ZipFile(apk)){assertNotNull(zip.getEntry("assets/dict_config.txt"));var es=zip.entries();while(es.hasMoreElements()){var e=es.nextElement();if(!e.getName().matches("classes(?:[0-9]+)?\\.dex"))continue;
   try(var in=new BufferedInputStream(zip.getInputStream(e))){for(var c:DexBackedDexFile.fromInputStream(null,in).getClasses())for(var m:c.getMethods())if(m.getImplementation()!=null){
    boolean sequence=false,gzip=false;for(var i:m.getImplementation().getInstructions())if(i instanceof ReferenceInstruction r){
     if(r.getReference() instanceof StringReference str){if(str.getString().contains("read sequence detail from file,name:"))sequence=true;if(c.getType().equals("Lcom/huawei/hwfoundationmodel/trackmodel/MotionPath;")&&str.getString().equals("tp=lbs"))motionPath=true;}
     if(r.getReference() instanceof com.android.tools.smali.dexlib2.iface.reference.MethodReference call&&call.getDefiningClass().equals("Ljava/util/zip/GZIPInputStream;"))gzip=true;
    }
    if(sequence&&m.getReturnType().equals("Ljava/lang/String;")&&m.getParameterTypes().equals(List.of("Ljava/lang/String;")))sequenceReaders.add(c.getType()+"#"+m.getName());
    if(gzip&&c.getType().equals("Lcom/huawei/hihealth/util/HiZipUtil;")&&m.getReturnType().equals("Ljava/lang/String;")&&m.getParameterTypes().equals(List.of("Ljava/lang/String;")))gzipReaders.add(m.getName());
   }}
  }}assertEquals(1,sequenceReaders.size());assertEquals(1,gzipReaders.size());assertTrue(motionPath);
 }
 @Test public void exportNativeSchemasAndAdaptedQueries()throws Exception {
  String apk=System.getenv("WATCHLINK_OHEALTH_APK"),out=System.getenv("WATCHLINK_CONTRACT_OUTPUT");Assume.assumeTrue(apk!=null&&out!=null);
  CloudPolicy.replace(CloudPolicy.TABLES.stream().map(t->new CloudPolicy.Range("account-a",t.name(),0,20,20261205,20261205)).toList());
  List<String> schema=List.of();Set<String> queries=new TreeSet<>();
  try(var zip=new ZipFile(apk)){var es=zip.entries();while(es.hasMoreElements()){var e=es.nextElement();if(!e.getName().matches("classes(?:[0-9]+)?\\.dex"))continue;
   try(var in=new BufferedInputStream(zip.getInputStream(e))){for(var c:DexBackedDexFile.fromInputStream(null,in).getClasses()){
    List<String> tables=new ArrayList<>();for(var m:c.getMethods())if(m.getImplementation()!=null)for(var i:m.getImplementation().getInstructions())if(i instanceof ReferenceInstruction r&&r.getReference() instanceof StringReference str){String sql=str.getString();
     if(sql.startsWith("CREATE TABLE IF NOT EXISTS `DB"))tables.add(sql);
     if(sql.toLowerCase(Locale.ROOT).startsWith("select ")){String adapted=CloudPolicy.adaptSql(HrvQuery.adaptSql(sql,true,true));if(!adapted.equals(sql))queries.add(adapted);}
    }if(tables.size()>schema.size())schema=tables;
   }}
  }}
  assertTrue("Room schema missing",schema.size()>70);assertTrue("Upload queries missing",queries.size()>20);
  String workoutSchema=schema.stream().filter(s->s.contains("`DBOneTimeSport`")).findFirst().orElseThrow();
  for(String column:List.of("data_version","device_category","data","sync_status","updated"))assertTrue("Workout correction column "+column,workoutSchema.contains("`"+column+"`"));
  var lines=new ArrayList<String>();for(String s:schema)lines.add("schema\t"+Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)));for(String s:queries)lines.add("query\t"+Base64.getEncoder().encodeToString(s.getBytes(StandardCharsets.UTF_8)));
  for(var t:CloudPolicy.TABLES){lines.add("column\t"+t.name()+"\t"+t.time()+"\t"+t.source()+"\t"+t.updated());}
  for(String table:List.of("DBPhysicalMentalStatus","DBPhysicalMentalStat","DBSportDataStat")){
   String sql=CloudPolicy.adaptSql("SELECT * FROM "+table+" WHERE ssoid=? AND sync_status=0");lines.add("fixture\t"+Base64.getEncoder().encodeToString(sql.getBytes(StandardCharsets.UTF_8)));
  }
  // Compile the real sparse-history predicate in SQLite as well as checking tree depth in JVM.
  List<CloudPolicy.Range> sparse=new ArrayList<>();for(int i=0;i<4000;i++)sparse.add(new CloudPolicy.Range("account-a","DBHeartRate",i*3L,i*3L,20261205,20261205));
  CloudPolicy.replace(sparse);String stress=CloudPolicy.adaptSql("SELECT * FROM DBHeartRate WHERE ssoid=? AND sync_status=0");
  lines.add("query\t"+Base64.getEncoder().encodeToString(stress.getBytes(StandardCharsets.UTF_8)));
  Files.write(Path.of(out),lines,StandardCharsets.UTF_8);CloudPolicy.reset();
 }
}
