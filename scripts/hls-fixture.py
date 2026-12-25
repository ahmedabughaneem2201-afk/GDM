"""Local-only end-to-end test with the APK's bundled yt-dlp and host FFmpeg."""
from http.server import ThreadingHTTPServer,SimpleHTTPRequestHandler
from pathlib import Path
import tempfile,threading,subprocess as sp,json,sys,os,zipfile
def run(*a):
    return sp.check_output(a,stderr=sp.STDOUT,text=True)
class Server(SimpleHTTPRequestHandler):
    def log_message(self,*a): pass
    def do_GET(self):
        seen.append(self.path)
        if self.path=='/720_1.ts' and interrupt:
            self.send_error(503)
            return
        super().do_GET()
with tempfile.TemporaryDirectory() as folder:
    with zipfile.ZipFile(sys.argv[1]) as apk:
        Path(folder,'yt').write_bytes(apk.read('res/raw/ytdlp'))
    os.chdir(folder)
    print('yt-dlp',run(sys.executable,'yt','--version').strip(),flush=True)
    lines=['#EXTM3U','#EXT-X-VERSION:3','#EXT-X-MEDIA:TYPE=AUDIO,GROUP-ID="sound",NAME="Arabic",LANGUAGE="ar",DEFAULT=YES,AUTOSELECT=YES,URI="audio.m3u8"']
    def make(name,source,*args):
        run('ffmpeg','-v','error','-f','lavfi','-i',source,'-t','4',*args,'-f','hls','-hls_time','1','-hls_list_size','0','-hls_segment_filename',f'{name}_%d.ts',f'{name}.m3u8')
    make('audio','sine=frequency=750:sample_rate=44100','-c:a','aac')
    for h in (360,720,1080):
        w=h*16//9
        make(h,f'testsrc2=size={w}x{h}:rate=10','-c:v','libx264','-threads','2','-preset','ultrafast','-g','10','-sc_threshold','0','-an')
        lines.extend([f'#EXT-X-STREAM-INF:BANDWIDTH={h*2000},RESOLUTION={w}x{h},CODECS="avc1.42e01e,mp4a.40.2",AUDIO="sound"',f'{h}.m3u8'])
    Path('master.m3u8').write_text('\n'.join(lines)+'\n')
    server=ThreadingHTTPServer(('127.0.0.1',0),Server)
    threading.Thread(target=server.serve_forever,daemon=True).start()
    seen=[]
    interrupt=False
    try:
        for h in (720,360,1080,480):
            sel=f'bestvideo[height={h}]+bestaudio[language=ar]'
            args=[sys.executable,'yt','--ignore-config','--no-playlist','--continue','--abort-on-unavailable-fragments','--fragment-retries','0','--concurrent-fragments','1','--merge-output-format','mp4','-f',sel,'-o',f'result{h}.%(ext)s',f'http://127.0.0.1:{server.server_port}/master.m3u8']
            if h==720:
                interrupt=True
                result=sp.run(args,capture_output=True,text=True)
                assert result.returncode and '/720_1.ts' in seen,result.stdout+result.stderr
                interrupt=False
                assert not Path('result720.mp4').exists()
            result=sp.run(args,capture_output=True,text=True)
            if h==480:
                assert result.returncode and 'not available' in result.stderr, result.stderr
                print('absent quality refused')
                continue
            assert result.returncode==0,result.stdout+result.stderr
            streams=json.loads(run('ffprobe','-v','error','-show_streams','-of','json',f'result{h}.mp4'))['streams']
            assert sorted(t['codec_type'] for t in streams)==['audio','video']
            assert next(t['height'] for t in streams if t['codec_type']=='video')==h
            assert all(float(t['duration'])>=3.9 for t in streams)
            print(h,'video and audio verified',flush=True)
        assert seen.count('/720_0.ts')==1,seen
        print('resume retained first segment')
    finally:server.shutdown()
