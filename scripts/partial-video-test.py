"""Decode a frame from an actual 1 percent prefix. Host codec control, not Android QA."""
import subprocess as sp,tempfile,pathlib
with tempfile.TemporaryDirectory() as d:
    for name,flags,expected in [('fast.mp4',['-movflags','faststart'],True),('late.mp4',[],False),('video.ts',[],True),('video.mkv',[],True)]:
        path=pathlib.Path(d,name)
        sp.check_call(['ffmpeg','-v','error','-f','lavfi','-i','testsrc2=size=480x270:rate=24','-t','50','-c:v','libx264','-preset','ultrafast','-threads','2',*flags,str(path)])
        sample=pathlib.Path(d,'start')
        sample.write_bytes(path.read_bytes()[:path.stat().st_size//100])
        frame=sp.run(['ffmpeg','-v','quiet','-i',str(sample),'-frames:v','1','-f','rawvideo','-'],stdout=sp.PIPE)
        print(name,sample.stat().st_size,'bytes, decoded:',bool(frame.stdout))
        assert bool(frame.stdout)==expected
