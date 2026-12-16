"""RuStore 3.10 UX regression matrix; build debug and debugAndroidTest APKs first.

python tools/run-port-3.10-tests.py 25
python tools/run-port-3.10-tests.py 32 --without-google-services
python tools/run-port-3.10-tests.py 37 --live-playback
Without --live-playback only offline regression tests run. Uses emulator-5580;
never chooses the first connected device or installs on a physical phone.
"""
from pathlib import Path
import argparse, json, os, re, subprocess, time
from datetime import datetime, timezone

ROOT=Path(__file__).resolve().parents[1]

SDK=Path(os.environ.get('ANDROID_HOME') or os.environ.get('ANDROID_SDK_ROOT') or str(Path(os.environ['LOCALAPPDATA'])/'Android/Sdk'))
ADB=str(SDK/'platform-tools/adb.exe')
SERIAL='emulator-5580'
parser=argparse.ArgumentParser()
parser.add_argument('api',choices=['21','22','25','28','32','36','37'])
parser.add_argument('--mode',choices=['light','dark','tablet-dark-font150','small-light-font150','purchase-small-light','purchase-small-dark','purchase-font160-light','purchase-font160-dark','small-dark-font200','tablet-dark'],default='light')
parser.add_argument('--classes',help='Comma-separated test class names without the package prefix')
parser.add_argument('--live-playback',action='store_true')
parser.add_argument('--output',type=Path,default=ROOT/'artifacts/port-3.10-tests'/datetime.now(timezone.utc).strftime('%Y%m%d-%H%M%S'))
parser.add_argument('--language',choices=['en','ru','de','fr'])
parser.add_argument('--without-google-services',action='store_true',help='Temporarily disable GMS and Play Store on this disposable emulator only')
parser.add_argument('--system-animations',action='store_true',help='Use normal system animation scales instead of disabling them; restores previous values afterward')
args=parser.parse_args()
if not args.classes:
    args.classes=('TimerRewardPlaybackTest,YandexRewardPlaybackTest' if args.live_playback else
        'OnboardingTest,HelpScreensTest,MainUxTest,CycleSettingsUiTest,SettingsStepperTest,StepperHoldTest,SettingsLayoutTest,SystemLanguageTest,SettingsNavigationTest,CoreUiRegressionTest,MainFlowTest,TimerRewardUiTest,RewardedDialogTest,SessionTimerUiTest,LifetimePurchaseUiTest,ManualReviewNavigationTest,FaqReviewTest,AndroidCompatibilityTest')
if 'PlaybackTest' in args.classes and not args.live_playback:
    parser.error('Playback tests require explicit --live-playback (demo ads only)')
OUT=args.output.resolve()
OUT.mkdir(parents=True,exist_ok=True)
avds={'21':'MMover_API_21','22':'MMover_API_22','25':'Small_Phone','28':'Pixel_3','32':'Pixel_6_Pro','36':'Medium_Phone_API_36','37':'MMover_API_37'}
tag=f'api{args.api}-{args.mode}'+('-'+args.language if args.language else '')+('-live' if args.live_playback else '')
if args.without_google_services: tag += '-no-gms'
assert not (OUT/f'{tag}-instrumentation.log').exists(), 'Use a new output directory to preserve earlier results'

def adb(*argv,timeout=60,check=True):
    p=subprocess.run([ADB,'-s',SERIAL,*argv],capture_output=True,timeout=timeout)
    s=p.stdout.decode('utf-8',errors='replace')+p.stderr.decode('utf-8',errors='replace')
    if check and p.returncode: raise RuntimeError(s)
    return s.strip()

devices=subprocess.check_output([ADB,'devices'],text=True)
assert SERIAL not in devices, 'Reserved emulator port already in use'
stdout=(OUT/f'{tag}-emulator.out.log').open('w',encoding='utf-8')
stderr=(OUT/f'{tag}-emulator.err.log').open('w',encoding='utf-8')
process=subprocess.Popen([str(SDK/'emulator/emulator.exe'),'-avd',avds[args.api],'-port','5580',
    '-read-only','-no-snapshot','-no-window','-no-audio','-no-boot-anim'] +
    # API 37 image rev 7: goldfish H.264 fails with queueCSDInputBuffer error 14.
    # Use the real Android software codec; never synthesize an SDK reward.
    (['-feature','-HardwareDecoder'] if args.api=='37' else []),stdout=stdout,stderr=stderr,
    creationflags=subprocess.CREATE_NO_WINDOW)
log_process=None
log_file=None
old={}
old_night=None
old_size=None
old_density=None
disabled_for_test=[]
try:
    print('Booting',tag,avds[args.api],flush=True)
    deadline=time.monotonic()+180
    while time.monotonic()<deadline:
        if adb('shell','getprop','sys.boot_completed',check=False)=='1': break
        time.sleep(2)
    else: raise RuntimeError('Emulator boot timed out')
    assert adb('shell','getprop','ro.build.version.sdk')==args.api
    adb('shell','input','keyevent','82')
    # Keep installer diagnostics too: an APK transport timeout occurs before instrumentation.
    adb('logcat','-c')
    log_file=(OUT/f'{tag}-full-logcat.log').open('wb')
    log_process=subprocess.Popen([ADB,'-s',SERIAL,'logcat','-v','threadtime'],
        stdout=log_file,stderr=subprocess.STDOUT,creationflags=subprocess.CREATE_NO_WINDOW)
    for apk in ['app/build/outputs/apk/debug/app-debug.apk','app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk']:
        print(adb('install','--no-streaming','-r','-t',str(ROOT/apk),timeout=120),flush=True)
    settings=[('global',key) for key in ['window_animation_scale','transition_animation_scale','animator_duration_scale']]+[('system','font_scale')]
    # Some AVDs expose a hardware keyboard. These phone UI tests require the software IME.
    # Restore the previous policy in finally, just like font size and animation settings.
    settings.append(('secure', 'show_ime_with_hard_keyboard'))
    if args.without_google_services:
        # Disabling GMS makes preinstalled apps post service-availability alerts.
        # Their heads-up windows can intercept Espresso touches outside our app.
        settings.append(('global','heads_up_notifications_enabled'))
    old={(space,key):adb('shell','settings','get',space,key) for space,key in settings}
    old_size=re.search(r'Override size: ([0-9]+x[0-9]+)',adb('shell','wm','size'))
    old_density=re.search(r'Override density: ([0-9]+)',adb('shell','wm','density'))
    old_night=re.search(r'Night mode: (\w+)',adb('shell','cmd','uimode','night',check=False))
    for space,key in settings:
        if key=='font_scale':
            value='2.0' if 'font200' in args.mode else '1.6' if 'font160' in args.mode else '1.5' if 'font150' in args.mode else '1.0'
        elif key=='heads_up_notifications_enabled':
            value='0'
        elif key=='show_ime_with_hard_keyboard':
            value='1'
        else:
            value='1' if args.live_playback or args.system_animations else '0'
        adb('shell','settings','put',space,key,value)
    (OUT/f'{tag}-keyboard-config.json').write_text(json.dumps({
        'before': old[('secure', 'show_ime_with_hard_keyboard')],
        'during': adb('shell','settings','get','secure','show_ime_with_hard_keyboard'),
        'configuration': adb('shell','am','get-config',check=False),
    }, indent=2), encoding='utf-8')
    if args.mode == 'small-dark-font200':
        adb('shell','wm','size','640x1136'); adb('shell','wm','density','320')
    if args.mode.startswith('tablet'):
        adb('shell','wm','size','1600x2560'); adb('shell','wm','density','240')
    if args.mode.startswith('purchase-'):
        adb('shell','wm','size','640x960' if 'small' in args.mode else '640x1280'); adb('shell','wm','density','320')
    if int(args.api)>=29:
        adb('shell','cmd','uimode','night','yes' if 'dark' in args.mode else 'no')
    if args.without_google_services:
        installed=set(adb('shell','pm','list','packages').splitlines())
        already_disabled=set(adb('shell','pm','list','packages','-d').splitlines())
        for package in ['com.google.android.gms','com.android.vending']:
            if 'package:'+package in installed and 'package:'+package not in already_disabled:
                adb('shell','pm','disable-user','--user','0',package)
                disabled_for_test.append(package)
        status=adb('shell','pm','list','packages','-d')
        (OUT/f'{tag}-disabled-packages.txt').write_text(status,encoding='utf-8')
        assert all('package:'+package in status for package in disabled_for_test)
        # API 32 supports this shell command. Older images may lack it; Back
        # closes a system shade before any application test Activity is launched.
        collapse=adb('shell','cmd','statusbar','collapse',check=False)
        if any(word in collapse.lower() for word in ['unknown','not found','can\'t find','error','exception']):
            adb('shell','input','keyevent','KEYCODE_BACK',check=False)
    adb('shell','am','force-stop','com.divinegames.mmover')
    adb('logcat','-c')
    # The stream already records from before installation, including on API 25's small ring buffer.
    classes=','.join('com.divinegames.mmover.'+c for c in args.classes.split(','))
    print('Running',tag,args.classes,flush=True)
    extra=['-e','portNight','yes' if 'dark' in args.mode else 'no']
    if args.language: extra += ['-e','portLanguage',args.language]
    if args.live_playback: extra += ['-e','livePlayback','true']
    result=adb('shell','am','instrument','-w','-r',*extra,'-e','class',classes,
        'com.divinegames.mmover.test/androidx.test.runner.AndroidJUnitRunner',timeout=1200,check=False)
    (OUT/f'{tag}-instrumentation.log').write_text(result,encoding='utf-8')
    for folder in ['lifetime-purchase','faq-review','settings-ui','android5-compatibility','session-timer','timer-access','ui-three-checks','header-checks','api36-checks','main-ux','cycle-ux','cycle-settings','help-screens','onboarding','settings-layout','porting-help']:
        adb('pull',f'/sdcard/Android/data/com.divinegames.mmover/files/{folder}',str(OUT/f'{tag}-{folder}'),check=False)
    adb('pull','/sdcard/Android/media/com.divinegames.mmover/additionalTestOutputDir',
        str(OUT/f'{tag}-espresso-output'),check=False)
    (OUT/f'{tag}-activity.txt').write_text(adb('shell','dumpsys','activity','top'),encoding='utf-8')
    for filename in ['rewarded-complete.png','rewarded-close-tree.txt']:
        adb('pull',f'/sdcard/Android/data/com.divinegames.mmover/files/{filename}',str(OUT/f'{tag}-{filename}'),check=False)
    crash=adb('logcat','-d','-b','crash')
    (OUT/f'{tag}-crash.log').write_text(crash,encoding='utf-8')
    print(result[-1500:] if 'OK (' in result else result[-14000:],flush=True)
    assert 'OK (' in result and 'FAILURES!!!' not in result and 'INSTRUMENTATION_FAILED' not in result
    assert not crash.strip(),crash
finally:
    if log_process is not None:
        log_process.terminate()
        try: log_process.wait(timeout=5)
        except subprocess.TimeoutExpired:
            log_process.kill()
            log_process.wait(timeout=5)
    if log_file is not None: log_file.close()
    for package in disabled_for_test:
        adb('shell','pm','enable','--user','0',package,check=False)
    for (space,key),value in old.items():
        if value=='null': adb('shell','settings','delete',space,key,check=False)
        else: adb('shell','settings','put',space,key,value,check=False)
    if old:
        (OUT/f'{tag}-restored-settings.json').write_text(json.dumps({
            f'{space}.{key}': {'before': value, 'after': adb('shell','settings','get',space,key,check=False)}
            for (space,key),value in old.items()
        }, indent=2), encoding='utf-8')
    if old:
        adb('shell','wm','size',old_size.group(1) if old_size else 'reset',check=False)
        adb('shell','wm','density',old_density.group(1) if old_density else 'reset',check=False)
        if old_night: adb('shell','cmd','uimode','night',old_night.group(1),check=False)
    adb('emu','kill',check=False)
    try: process.wait(timeout=20)
    except subprocess.TimeoutExpired: process.terminate()
    stdout.close(); stderr.close()
    # The launcher can exit before ADB removes the emulator's offline entry.
    deadline=time.monotonic()+30
    while SERIAL in subprocess.check_output([ADB,'devices'],text=True,timeout=10):
        if time.monotonic()>=deadline: raise RuntimeError('Emulator did not release its ADB port')
        time.sleep(1)
