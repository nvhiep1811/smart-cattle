package com.smartcattle.core_service.integration.attachment;

import java.io.DataInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;
import java.util.ArrayList;
import java.util.List;
import java.util.zip.CRC32;
import java.util.zip.Inflater;
import java.util.zip.DataFormatException;
import javax.imageio.ImageIO;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObject;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.RandomAccessReadBufferedFile;
import org.apache.pdfbox.pdfparser.PDFParser;
import org.apache.pdfbox.filter.FilterFactory;

/** Standalone helper only: no Spring, credentials, preview, action execution or URL loading. */
public final class AttachmentValidationMain {
    private static final long MIB=1024L*1024;
    private static final Set<String> BLOCKED_KEYS=Set.of("JS","AA","OpenAction","EmbeddedFiles","EF","XFA",
            "RichMediaContent","RichMediaSettings","URI");
    private static final Set<String> BLOCKED_ACTIONS=Set.of("JavaScript","Launch","SubmitForm","ImportData",
            "GoToR","GoToE","Rendition","RichMediaExecute","Sound","Movie","URI");
    private AttachmentValidationMain() {}

    public static void main(String[] args) {
        if(args.length!=3) { System.out.println("UNAVAILABLE"); return; }
        try { System.out.println(evaluate(Path.of(args[0]),args[1],Long.parseLong(args[2]))); }
        catch(RuntimeException failure) { System.out.println("UNAVAILABLE"); }
    }

    public static String evaluate(Path file,String type,long expectedBytes) {
        try {
            boolean pdf="application/pdf".equals(type);
            require(pdf || "image/png".equals(type) || "image/jpeg".equals(type));
            require(expectedBytes>0 && expectedBytes<=(pdf ? 10*MIB : 5*MIB));
            require(Files.isRegularFile(file,LinkOption.NOFOLLOW_LINKS) && Files.size(file)==expectedBytes);
            if(pdf) pdf(file); else image(file,type);
            return "VALID\t"+type;
        } catch(IOException | PolicyViolation failure) { return "REJECTED"; }
    }

    private static void image(Path file,String type) throws IOException {
        if("image/png".equals(type)) pngStructure(file); else jpegStructure(file);
        try(var input=ImageIO.createImageInputStream(file.toFile())) {
            require(input!=null);
            var readers=ImageIO.getImageReaders(input); require(readers.hasNext());
            var reader=readers.next();
            try {
                reader.addIIOReadWarningListener((source,warning)->{ throw new PolicyViolation(); });
                reader.setInput(input,false,true);
                String format=reader.getFormatName();
                require(type.equals("image/png") ? format.equalsIgnoreCase("png") : format.equalsIgnoreCase("jpeg"));
                dimensions(reader.getWidth(0),reader.getHeight(0));
                require(reader.getNumImages(true)==1);
                var decoded=reader.read(0); if(decoded==null) throw new PolicyViolation();
                dimensions(decoded.getWidth(),decoded.getHeight()); decoded.flush();
            } finally { reader.dispose(); }
        }
    }

    private static void pngStructure(Path file) throws IOException {
        try(var input=new DataInputStream(Files.newInputStream(file))) {
            require(input.readLong()==0x89504e470d0a1a0aL);
            boolean header=false,data=false,end=false,dataEnded=false,palette=false;
            long remaining=Files.size(file)-8,decodedBytes=0; int color=0;
            var compressed=new ByteArrayOutputStream();
            byte[] buffer=new byte[8192];
            while(!end) {
                require(remaining>=12);
                long length=Integer.toUnsignedLong(input.readInt()); byte[] name=input.readNBytes(4);
                require(name.length==4 && length<=remaining-12);
                String chunk=new String(name,StandardCharsets.US_ASCII);
                require(chunk.matches("[A-Za-z]{4}") && !Set.of("acTL","fcTL","fdAT").contains(chunk));
                require(Character.isUpperCase(chunk.charAt(2))); // Reserved PNG chunk-name bit.
                require(header || chunk.equals("IHDR"));
                require(Character.isLowerCase(chunk.charAt(0)) || Set.of("IHDR","PLTE","IDAT","IEND").contains(chunk));
                var crc=new CRC32(); crc.update(name);
                if(data && !chunk.equals("IDAT")) dataEnded=true;
                if(chunk.equals("IDAT")) require(!dataEnded && (color!=3 || palette));
                if(chunk.equals("PLTE")) {
                    require(!palette && !data && color!=0 && color!=4 && length>0 && length<=768 && length%3==0);
                    palette=true;
                }
                if(chunk.equals("IHDR")) {
                    require(!header && length==13); byte[] bytes=input.readNBytes(13); require(bytes.length==13);
                    crc.update(bytes); decodedBytes=pngDecodedBytes(bytes); color=bytes[9]&255; header=true;
                } else {
                    for(long left=length;left>0;) {
                        int count=input.read(buffer,0,(int)Math.min(buffer.length,left)); require(count>0);
                        crc.update(buffer,0,count); if(chunk.equals("IDAT")) compressed.write(buffer,0,count); left-=count;
                    }
                }
                require(crc.getValue()==Integer.toUnsignedLong(input.readInt()));
                if(chunk.equals("IDAT")) data=true;
                if(chunk.equals("IEND")) { require(length==0 && data); end=true; }
                remaining-=length+12;
            }
            require(remaining==0 && input.read()==-1);
            pngInflated(compressed.toByteArray(),decodedBytes);
        }
    }

    private static long pngDecodedBytes(byte[] header) {
        long width=unsignedInt(header,0),height=unsignedInt(header,4); dimensions(width,height);
        int depth=header[8]&255,color=header[9]&255,interlace=header[12]&255;
        require(header[10]==0 && header[11]==0 && (interlace==0 || interlace==1));
        int channels=switch(color) { case 0,3 -> 1; case 2 -> 3; case 4 -> 2; case 6 -> 4; default -> 0; };
        require(channels>0 && (color==0 || color==3 ? Set.of(1,2,4,8,16).contains(depth) && (color!=3 || depth!=16)
                : depth==8 || depth==16));
        if(interlace==0) return height*(1+(width*channels*depth+7)/8);
        int[] x={0,4,0,2,0,1,0},y={0,0,4,0,2,0,1},dx={8,8,4,4,2,2,1},dy={8,8,8,4,4,2,2};
        long total=0;
        for(int i=0;i<7;i++) {
            long columns=width<=x[i] ? 0 : (width-x[i]+dx[i]-1)/dx[i];
            long rows=height<=y[i] ? 0 : (height-y[i]+dy[i]-1)/dy[i];
            if(columns>0 && rows>0) total+=rows*(1+(columns*channels*depth+7)/8);
        }
        return total;
    }
    private static void pngInflated(byte[] compressed,long expected) {
        var inflater=new Inflater(); inflater.setInput(compressed); byte[] buffer=new byte[8192]; long total=0;
        try {
            while(!inflater.finished()) {
                int count=inflater.inflate(buffer); total+=count; require(total<=expected);
                require(count>0 || inflater.finished());
            }
            require(total==expected && inflater.getRemaining()==0);
        } catch(DataFormatException malformed) { throw new PolicyViolation(); }
        finally { inflater.end(); }
    }

    private static long unsignedInt(byte[] bytes,int offset) {
        return ((bytes[offset]&255L)<<24)|((bytes[offset+1]&255L)<<16)|((bytes[offset+2]&255L)<<8)|(bytes[offset+3]&255L);
    }
    private static void dimensions(long width,long height) {
        require(width>0 && height>0 && width<=20_000_000L/height);
    }

    private static void jpegStructure(Path path) throws IOException {
        try(var file=new RandomAccessFile(path.toFile(),"r")) {
            require(file.readUnsignedShort()==0xffd8); int carried=-1; boolean scan=false;
            while(true) {
                int marker=carried; carried=-1;
                if(marker<0) {
                    require(file.readUnsignedByte()==255);
                    do { marker=file.readUnsignedByte(); } while(marker==255);
                }
                if(marker==0xd9) { require(scan && file.getFilePointer()==file.length()); return; }
                require(marker!=0 && marker!=0xd8 && marker!=0xdc && !(marker>=0xd0 && marker<=0xd7));
                int length=file.readUnsignedShort(); require(length>=2 && length-2<=file.length()-file.getFilePointer());
                file.seek(file.getFilePointer()+length-2);
                if(marker==0xda) {
                    scan=true;
                    while(true) {
                        int value=file.readUnsignedByte(); if(value!=255) continue;
                        do { value=file.readUnsignedByte(); } while(value==255);
                        if(value==0 || (value>=0xd0 && value<=0xd7)) continue;
                        carried=value; break;
                    }
                }
            }
        }
    }

    private static void pdf(Path path) throws IOException {
        try(var file=new RandomAccessFile(path.toFile(),"r")) {
            byte[] header=new byte[5]; file.readFully(header); require(new String(header,StandardCharsets.US_ASCII).equals("%PDF-"));
            long end=file.length();
            while(end>0) { file.seek(end-1); int b=file.read(); if(b==9 || b==10 || b==12 || b==13 || b==32) end--; else break; }
            require(end>=5); file.seek(end-5); byte[] eof=new byte[5]; file.readFully(eof);
            require(new String(eof,StandardCharsets.US_ASCII).equals("%%EOF"));
        }
        try(var input=new RandomAccessReadBufferedFile(path); var document=new PDFParser(input).parse(false)) {
            require(!document.isEncrypted() && document.getNumberOfPages()>0 && document.getNumberOfPages()<=200);
            var graph=new GraphBudget(); graph.visit(document.getDocument().getTrailer(),0);
            require(document.getDocument().getXrefTable().size()<=100_000);
            for(var key:document.getDocument().getXrefTable().keySet()) {
                graph.visit(document.getDocument().getObjectFromPool(key),0);
            }
        }
    }
    private static final class GraphBudget {
        private final Set<COSBase> seen=Collections.newSetFromMap(new IdentityHashMap<>());
        private long inflated;
        void visit(COSBase value,int depth) throws IOException {
            if(value==null || !seen.add(value)) return;
            require(depth<=64 && seen.size()<=100_000);
            if(value instanceof COSObject object) { visit(object.getObject(),depth+1); }
            else if(value instanceof COSDictionary dictionary) {
                require(dictionary.size()<=1000);
                for(var key:dictionary.keySet()) require(!BLOCKED_KEYS.contains(key.getName()));
                if(dictionary.getDictionaryObject(COSName.S) instanceof COSName action) require(!BLOCKED_ACTIONS.contains(action.getName()));
                if(dictionary.getDictionaryObject(COSName.TYPE) instanceof COSName kind) {
                    require(!Set.of("EmbeddedFile","RichMedia","Movie","Sound").contains(kind.getName()));
                }
                for(var key:dictionary.keySet()) visit(dictionary.getItem(key),depth+1);
                if(dictionary instanceof COSStream stream) decode(stream);
            } else if(value instanceof COSArray array) {
                require(array.size()<=100_000); for(int i=0;i<array.size();i++) visit(array.get(i),depth+1);
            }
        }
        private void decode(COSStream stream) throws IOException {
            List<COSName> filters=new ArrayList<>(); COSBase names=stream.getFilters();
            if(names instanceof COSName name) filters.add(name);
            else if(names instanceof COSArray array) {
                require(array.size()<=4);
                for(int i=0;i<array.size();i++) { require(array.getObject(i) instanceof COSName); filters.add((COSName)array.getObject(i)); }
            } else require(names==null);
            InputStream input=stream.createRawInputStream();
            try {
                if(filters.isEmpty()) {
                    byte[] buffer=new byte[8192]; int count;
                    while((count=input.read(buffer))!=-1) account(count);
                }
                for(int index=0;index<filters.size();index++) {
                    predictorBudget(stream,index);
                    var output=new BudgetOutput();
                    // Do not call COSStream.createInputStream(): it prebuffers unbounded filter output.
                    // Count every intermediate output before buffer growth, not just the final decoded stream.
                    FilterFactory.INSTANCE.getFilter(filters.get(index)).decode(input,output,stream,index);
                    input.close(); input=output.input();
                }
            } finally { input.close(); }
        }
        private void predictorBudget(COSStream stream,int index) {
            COSBase params=stream.getDictionaryObject(COSName.DP,COSName.DECODE_PARMS);
            if(params instanceof COSArray array) params=index<array.size() ? array.getObject(index) : null;
            if(params instanceof COSDictionary dictionary) {
                long colors=dictionary.getInt(COSName.getPDFName("Colors"),1);
                long columns=dictionary.getInt(COSName.getPDFName("Columns"),1);
                int bits=dictionary.getInt(COSName.BITS_PER_COMPONENT,8);
                require(colors>0 && colors<=32 && columns>0 && columns<=20_000_000 && Set.of(1,2,4,8,16).contains(bits));
                require((columns*colors*bits+7)/8<=MIB); // Bound predictor row allocation before filter decoding.
            }
        }
        private void account(int count) { require(count>=0 && count<=64*MIB-inflated); inflated+=count; }
        private final class BudgetOutput extends ByteArrayOutputStream {
            BudgetOutput() { super(8192); }
            @Override public synchronized void write(int value) { account(1); super.write(value); }
            @Override public synchronized void write(byte[] bytes,int offset,int length) { account(length); super.write(bytes,offset,length); }
            InputStream input() { return new ByteArrayInputStream(buf,0,count); } // No extra 64MiB array copy.
        }
    }
    private static void require(boolean condition) { if(!condition) throw new PolicyViolation(); }
    private static final class PolicyViolation extends RuntimeException {}
}
