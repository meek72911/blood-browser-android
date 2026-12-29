package io.meek.bloodreader;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.zip.CRC32;

/** Host JNI transport test. Synthetic documents and one Java worker. */
public final class RetainedQA extends RetainedWorker {
    private final int fault;
    private final ArrayList<int[]> commands = new ArrayList<>();
    private final ArrayList<Long> pixels = new ArrayList<>();
    private int sent, received;
    private ByteBuffer output;
    private static final int SIZE=320*400*4;
    private static void check(boolean value,String message) {
        if(!value)throw new AssertionError(message);
    }
    private void cmd(int op,int generation,int y,int expected){
        commands.add(new int[]{op,generation,y,expected});
    }
    RetainedQA(int fault){
        this.fault=fault;
        cmd(1,1,0,0);cmd(2,1,0,SIZE);
        for(int i=1;i<=40;i++)cmd(2,1,(i*59)%1300,SIZE);
        cmd(2,1,0,SIZE);
        cmd(4,2,0,0);cmd(2,1,0,-2);cmd(1,1,0,-2);cmd(2,2,0,-2);
        cmd(1,3,0,0);cmd(2,3,0,SIZE);
        cmd(2,3,16385,-1);cmd(2,3,16384,SIZE);
        cmd(3,3,0,0);cmd(2,3,0,-2);cmd(5,3,0,0);
    }
    byte[] next(long[] header){
        if (sent==commands.size()) return null;
        int[] c=commands.get(sent++);
        header[0]=1; header[1]=c[0]; header[2]=c[1]; header[3]=sent;
        if(c[0]==1){
            byte[] doc=Pages.bytes(c[1]==3?2:1);
            header[4]=320;header[5]=400;header[6]=4;header[8]=doc.length;
            if(fault==1)header[8]++;
            if(fault==2)header[4]=-1;
            if(fault==3)return new byte[65537];
            return doc;
        }
        header[7]=c[2];
        return new byte[0];
    }
    ByteBuffer reserve(int n) {
        check(n==SIZE,"Frame dimensions");
        if(fault==4)return ByteBuffer.allocate(n);
        if(fault==5)return ByteBuffer.allocateDirect(n-1);
        if(fault==6)throw new IllegalArgumentException("synthetic callback");
        if(output==null)output=ByteBuffer.allocateDirect(n);
        output.clear();
        return output;
    }
    void complete(long doc,long sequence,int status,int[] meta) {
        int[] c=commands.get(received++);
        check(sequence==received&&doc==c[1],"Wrong generation/sequence");
        check(status==c[3],"Unexpected status "+status+" @"+sequence);
        if(status>0){
            check(meta.length==4&&meta[0]>=400&&meta[1]==Math.min(meta[0]-400,c[2])
                  &&meta[2]==320&&meta[3]==400,"Invalid frame metadata");
            CRC32 crc=new CRC32();
            crc.update(output);
            pixels.add(crc.getValue());
        }else check(meta==null,"Metadata exposed on status");
    }
    public static void main(String[] args) {
        for(int i=0;i<=6;i++) {
            RetainedQA worker=new RetainedQA(i);
            try{
                int rc=worker.runSession();
                check(rc==(i==0?0:i<4?-20:-22) && i!=6, "Fault "+i+" returned "+rc);
                if(i==0) {
                    check(worker.received==worker.commands.size(),"Lost replies");
                    check(worker.pixels.get(0).equals(worker.pixels.get(41)),"Wrong return viewport");
                    check(!worker.pixels.get(0).equals(worker.pixels.get(42)),"Stale page");
                    check(!worker.pixels.get(0).equals(worker.pixels.get(1)),"No movement");
                    System.out.println("Host JNI "+worker.received+" replies, "+
                        worker.pixels.size()+" frames with scroll/reset/reopen/close PASS");
                }
            }catch(IllegalArgumentException ex){
                if(i!=6 || !"synthetic callback".equals(ex.getMessage()))throw ex;
            }
        }
        System.out.println("Host JNI 6 invalid header/buffer/callback cases PASS");
    }
}
