package com.elogistic.backend.platform.internal.infrastructure;

import com.elogistic.backend.platform.api.PrivateEvidenceStore;
import com.elogistic.backend.platform.api.PrivateEvidenceRetention;
import java.time.Clock;
import java.time.Instant;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.io.*;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.*;
import java.nio.file.attribute.*;
import java.security.MessageDigest;
import java.util.*;

/** Private filesystem bytes. Optional exact-object retention is isolated from existing Claim/Merchant stores. */
public final class FileSystemPrivateEvidenceStore implements PrivateEvidenceStore {
    private static final Set<PosixFilePermission> DIRECTORY=PosixFilePermissions.fromString("rwx------"),FILE=PosixFilePermissions.fromString("rw-------");
    private static final Set<AclEntryPermission> ACL=EnumSet.allOf(AclEntryPermission.class);
    private final Path root;private final UserPrincipal owner;private final boolean posix;
    private final boolean retentionEnabled;private final Clock clock;
    private final Object rootKey;private final byte[] rootIdentity;
    private static final String IDENTITY=".private-evidence-identity";
    public FileSystemPrivateEvidenceStore(Path root,List<Path> publicRoots){this(root,publicRoots,false,Clock.systemUTC());}
    /** Platform wiring only; excluded roots MUST include all public and other-feature private namespaces. */
    public static FileSystemPrivateEvidenceStore withDedicatedRetention(Path root,List<Path> excludedRoots){
        return new FileSystemPrivateEvidenceStore(root,excludedRoots,true,Clock.systemUTC());
    }
    FileSystemPrivateEvidenceStore(Path root,List<Path> publicRoots,boolean retentionEnabled,Clock clock){
        this.retentionEnabled=retentionEnabled;this.clock=Objects.requireNonNull(clock);
        try{
            if(root==null || !root.isAbsolute() || publicRoots==null || publicRoots.isEmpty())throw new IOException();
            this.root=root.normalize();if(this.root.getParent()==null)throw new IOException();
            // OS process principal, not the mutable JVM user.name property/environment display name.
            owner=this.root.getFileSystem().getUserPrincipalLookupService().lookupPrincipalByName(ProcessHandle.current().info().user().orElseThrow());
            posix=this.root.getFileSystem().supportedFileAttributeViews().contains("posix");
            directories(this.root.getParent());
            Path canonicalRoot=this.root.getParent().toRealPath().resolve(this.root.getFileName());
            for(Path publicRoot:publicRoots){
                if(publicRoot==null || !publicRoot.isAbsolute())throw new IOException();
                Path blocked=Files.exists(publicRoot)?publicRoot.toRealPath():publicRoot.normalize();
                if(this.root.startsWith(publicRoot.normalize()) || canonicalRoot.startsWith(blocked)
                    || retentionEnabled && (publicRoot.normalize().startsWith(this.root) || blocked.startsWith(canonicalRoot)))throw new IOException();
            }
            boolean created=false;
            try{if(posix)Files.createDirectory(this.root,PosixFilePermissions.asFileAttribute(DIRECTORY));else Files.createDirectory(this.root);created=true;}
            catch(FileAlreadyExistsException existing){/* Existing content is preserved and permissions are verified, never rewritten. */}
            if(created && !posix)privateAcl(this.root,true);
            directories(this.root);verifyPermissions(this.root,true);rootKey=Files.readAttributes(this.root,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey();
            rootIdentity=initializeIdentity();
        }catch(Exception unavailable){throw new IllegalStateException("PRIVATE_EVIDENCE_STORAGE_CONFIGURATION_INVALID");}
    }
    private static void directories(Path path)throws IOException{
        for(Path current=path;current!=null;current=current.getParent()){
            var attrs=Files.readAttributes(current,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(!attrs.isDirectory() || attrs.isSymbolicLink() || attrs.isOther())throw new IOException();
        }
    }
    private void privateAcl(Path path,boolean directory)throws IOException{
        var view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);if(view==null || !owner.equals(view.getOwner()))throw new IOException();
        var entry=AclEntry.newBuilder().setType(AclEntryType.ALLOW).setPrincipal(owner).setPermissions(ACL);
        if(directory)entry.setFlags(AclEntryFlag.FILE_INHERIT,AclEntryFlag.DIRECTORY_INHERIT);
        view.setAcl(List.of(entry.build()));
    }
    private void verifyPermissions(Path path,boolean directory)throws IOException{
        if(!owner.equals(Files.getOwner(path,LinkOption.NOFOLLOW_LINKS)))throw new IOException();
        if(posix){if(!Files.getPosixFilePermissions(path,LinkOption.NOFOLLOW_LINKS).equals(directory?DIRECTORY:FILE))throw new IOException();}
        else{
            var view=Files.getFileAttributeView(path,AclFileAttributeView.class,LinkOption.NOFOLLOW_LINKS);if(view==null)throw new IOException();
            Set<AclEntryPermission> allowed=EnumSet.noneOf(AclEntryPermission.class);
            for(var entry:view.getAcl()){
                if(!owner.equals(entry.principal()) || entry.type()!=AclEntryType.ALLOW)throw new IOException();allowed.addAll(entry.permissions());
            }
            if(!allowed.containsAll(ACL))throw new IOException();
        }
    }
    private void root()throws IOException{
        directories(root);verifyPermissions(root,true);
        if(rootKey!=null && !rootKey.equals(Files.readAttributes(root,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS).fileKey()))throw new IOException();
        byte[] actual=identity();try{if(!MessageDigest.isEqual(rootIdentity,actual))throw new IOException();}finally{Arrays.fill(actual,(byte)0);}
    }
    private byte[] initializeIdentity()throws IOException{
        Path path=root.resolve(IDENTITY);byte[] fresh=new byte[32];new java.security.SecureRandom().nextBytes(fresh);
        var options=Set.<OpenOption>of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,StandardOpenOption.SYNC,LinkOption.NOFOLLOW_LINKS);
        try{
            try(var channel=posix?FileChannel.open(path,options,PosixFilePermissions.asFileAttribute(FILE)):FileChannel.open(path,options)){
                if(!posix)privateAcl(path,false);verifyPermissions(path,false);var buffer=ByteBuffer.wrap(fresh);while(buffer.hasRemaining())channel.write(buffer);channel.force(true);
            }catch(FileAlreadyExistsException existing){/* Existing private identity is loaded, never overwritten. */}
            if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}
            return identity();
        }finally{Arrays.fill(fresh,(byte)0);}
    }
    private byte[] identity()throws IOException{
        Path path=root.resolve(IDENTITY);var attributes=file(path);if(attributes.size()!=32)throw new IOException();
        try(var input=Files.newInputStream(path,LinkOption.NOFOLLOW_LINKS)){byte[] value=input.readNBytes(33);if(value.length!=32){Arrays.fill(value,(byte)0);throw new IOException();}return value;}
    }
    private BasicFileAttributes privateFile(Path path)throws IOException{
        var attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
        if(!attrs.isRegularFile() || attrs.isSymbolicLink() || attrs.isOther() || attrs.size()>MAX_BYTES)throw new IOException();
        verifyPermissions(path,false);return attrs;
    }
    private BasicFileAttributes file(Path path)throws IOException{
        var attrs=privateFile(path);
        if(posix && ((Number)Files.getAttribute(path,"unix:nlink",LinkOption.NOFOLLOW_LINKS)).longValue()!=1)throw new IOException();
        return attrs;
    }
    private Path pending(UUID object){return root.resolve(".pod-stage-"+object);}
    private BasicFileAttributes pendingFile(Path path,Path destination)throws IOException{
        var attrs=privateFile(path);
        if(posix){
            long links=((Number)Files.getAttribute(path,"unix:nlink",LinkOption.NOFOLLOW_LINKS)).longValue();
            if(links!=1){
                if(links!=2)throw new IOException();
                // The only permitted second link is the exact unpublished→final handoff for this server object.
                var target=privateFile(destination);
                if(!Objects.equals(attrs.fileKey(),target.fileKey()) || !attrs.creationTime().equals(target.creationTime()))throw new IOException();
            }
        }
        return attrs;
    }
    private static void sameFile(BasicFileAttributes before,BasicFileAttributes after)throws IOException{
        if(!Objects.equals(before.fileKey(),after.fileKey()) || !before.creationTime().equals(after.creationTime()))throw new IOException();
    }
    @Override public Blob put(InputStream source){return write(UUID.randomUUID(),source);}
    private Blob write(UUID key,InputStream source){
        if(source==null)throw new Rejected();Path path=null;Object createdKey=null;FileTime createdTime=null;boolean owned=false,complete=false;byte[] buffer=new byte[8192];
        try{
            root();path=root.resolve(key.toString());
            var options=Set.<OpenOption>of(StandardOpenOption.CREATE_NEW,StandardOpenOption.WRITE,StandardOpenOption.SYNC,LinkOption.NOFOLLOW_LINKS);
            MessageDigest digest=MessageDigest.getInstance("SHA-256");long bytes=0;int empty=0;
            try(FileChannel channel=posix?FileChannel.open(path,options,PosixFilePermissions.asFileAttribute(FILE)):FileChannel.open(path,options)){
                owned=true;root();var created=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);createdKey=created.fileKey();createdTime=created.creationTime();
                if(!posix)privateAcl(path,false);verifyPermissions(path,false);
                int read;
                while((read=source.read(buffer,0,(int)Math.min(buffer.length,MAX_BYTES-bytes+1)))!=-1){
                    if(read==0){if(++empty>64)throw new IOException();continue;}empty=0;bytes+=read;if(bytes>MAX_BYTES)throw new Rejected();
                    digest.update(buffer,0,read);var value=ByteBuffer.wrap(buffer,0,read);while(value.hasRemaining())channel.write(value);
                }
                if(bytes==0)throw new Rejected();channel.force(true);
            }
            root();var attrs=file(path);if(attrs.size()!=bytes || !Objects.equals(createdKey,attrs.fileKey()) || !createdTime.equals(attrs.creationTime()))throw new IOException();
            if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}
            Blob result=new Blob(key,bytes,HexFormat.of().formatHex(digest.digest()));complete=true;return result;
        }catch(Rejected rejected){throw rejected;}catch(Exception unavailable){throw new Unavailable();}
        finally{
            Arrays.fill(buffer,(byte)0);
            if(owned && !complete && createdTime!=null)try{
                root();var attrs=Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(attrs.isRegularFile() && !attrs.isSymbolicLink() && Objects.equals(createdKey,attrs.fileKey()) && createdTime.equals(attrs.creationTime()))Files.delete(path);
            }catch(IOException unavailable){/* Private owned orphan remains unavailable; no false confirmed deletion. */}
        }
    }
    @Override public Blob put(UUID reservation,InputStream source){
        if(reservation==null||reservation.equals(new UUID(0,0))||source==null)throw new Rejected();
        if(retentionEnabled)return putDedicated(reservation,source);
        byte[] bytes=null;Path staged=null;Object stagedKey=null;FileTime stagedTime=null;
        try{
            bytes=PrivateEvidenceBytes.read(source);var expected=new Blob(reservation,bytes.length,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            root();Path destination=root.resolve(reservation.toString());
            if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS)){
                try(var existing=read(expected)){return expected;}
            }
            UUID temporary=UUID.randomUUID();write(temporary,new ByteArrayInputStream(bytes));
            staged=root.resolve(temporary.toString());var created=file(staged);stagedKey=created.fileKey();stagedTime=created.creationTime();
            // Expose only fully written/fsynced content; createLink never replaces another reservation.
            try{Files.createLink(destination,staged);}
            catch(FileAlreadyExistsException raced){try(var existing=read(expected)){return expected;}}
            root();var target=Files.readAttributes(destination,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
            if(target.isSymbolicLink()||!Objects.equals(stagedKey,target.fileKey())||!stagedTime.equals(target.creationTime()))throw new IOException();
            Files.delete(staged);staged=null;
            if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}
            try(var existing=read(expected)){return expected;}
        }catch(Rejected rejected){throw rejected;}catch(Exception unavailable){throw new Unavailable();}
        finally{
            if(bytes!=null)Arrays.fill(bytes,(byte)0);
            if(staged!=null)try{
                root();var current=Files.readAttributes(staged,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);
                if(current.isRegularFile()&&!current.isSymbolicLink()&&Objects.equals(stagedKey,current.fileKey())&&stagedTime.equals(current.creationTime()))Files.delete(staged);
            }catch(Exception retained){/* Private staged orphan remains denied; never delete another object. */}
        }
    }
    /** POD staging is derivable from the persisted server UUID, locked and resumable after process death. */
    private Blob putDedicated(UUID reservation,InputStream source){
        byte[] bytes=null,buffer=new byte[8192];
        try{
            bytes=PrivateEvidenceBytes.read(source);var expected=new Blob(reservation,bytes.length,HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes)));
            root();Path destination=root.resolve(reservation.toString()),staged=pending(reservation);
            if(Files.exists(destination,LinkOption.NOFOLLOW_LINKS) && !Files.exists(staged,LinkOption.NOFOLLOW_LINKS)){
                try(var ignored=read(expected)){return expected;}
            }
            java.nio.channels.FileChannel opened;boolean created=false;
            var options=Set.<OpenOption>of(StandardOpenOption.CREATE_NEW,StandardOpenOption.READ,StandardOpenOption.WRITE,StandardOpenOption.SYNC,LinkOption.NOFOLLOW_LINKS);
            try{opened=posix?FileChannel.open(staged,options,PosixFilePermissions.asFileAttribute(FILE)):FileChannel.open(staged,options);created=true;}
            catch(FileAlreadyExistsException existing){opened=FileChannel.open(staged,StandardOpenOption.READ,StandardOpenOption.WRITE,StandardOpenOption.SYNC,LinkOption.NOFOLLOW_LINKS);}
            try(var channel=opened){
                if(created&&!posix)privateAcl(staged,false);root();var openedFile=pendingFile(staged,destination);
                try(var lock=channel.tryLock()){
                    if(lock==null)throw new IOException();root();var before=pendingFile(staged,destination);sameFile(openedFile,before);
                    if(before.size()>bytes.length)throw new IOException();
                    // Resume only an exact prefix, never replace/truncate private bytes or a completed object.
                    channel.position(0);long offset=0;int empty=0;
                    while(offset<before.size()){
                        var chunk=ByteBuffer.wrap(buffer,0,(int)Math.min(buffer.length,before.size()-offset));int count=channel.read(chunk);
                        if(count<0 || count==0&&++empty>64)throw new IOException();if(count==0)continue;empty=0;
                        for(int i=0;i<count;i++)if(buffer[i]!=bytes[(int)offset+i])throw new IOException();offset+=count;
                    }
                    channel.position(before.size());var remaining=ByteBuffer.wrap(bytes,(int)before.size(),bytes.length-(int)before.size());
                    while(remaining.hasRemaining())channel.write(remaining);channel.force(true);
                    root();var complete=pendingFile(staged,destination);sameFile(before,complete);if(complete.size()!=bytes.length)throw new IOException();
                    try{Files.createLink(destination,staged);}
                    catch(FileAlreadyExistsException raced){
                        var target=privateFile(destination);
                        if(!Objects.equals(target.fileKey(),complete.fileKey()) || !target.creationTime().equals(complete.creationTime()))try(var ignored=read(expected)){}
                    }
                    root();sameFile(complete,pendingFile(staged,destination));Files.delete(staged);
                }
            }
            if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}
            try(var ignored=read(expected)){return expected;}
        }catch(Rejected rejected){throw rejected;}catch(Exception unavailable){throw new Unavailable();}
        finally{if(bytes!=null)Arrays.fill(bytes,(byte)0);Arrays.fill(buffer,(byte)0);}
    }
    private boolean purgePending(PrivateEvidenceRetention.DueBlob due,Blob expected,Instant deadline)throws IOException{
        Path path=pending(expected.key()),destination=root.resolve(expected.key().toString());BasicFileAttributes before;
        try{before=pendingFile(path,destination);}catch(NoSuchFileException absent){return false;}
        try(var channel=FileChannel.open(path,StandardOpenOption.READ,StandardOpenOption.WRITE,LinkOption.NOFOLLOW_LINKS);var lock=channel.tryLock()){
            if(lock==null)throw new IOException();root();sameFile(before,pendingFile(path,destination));recheck(due,expected,deadline);
            // Partial/unpublished data has no full digest yet. Exact derived UUID, root/owner/type/size/identity and the live due capability bind its deletion.
            Files.delete(path);
        }
        root();if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}return true;
    }
    @Override public Content read(Blob expected){
        if(expected==null)throw new Unavailable();byte[] bytes=null;
        try{
            root();Path path=root.resolve(expected.key().toString());var before=file(path);if(before.size()!=expected.bytes())throw new IOException();
            bytes=new byte[(int)expected.bytes()];
            try(var channel=Files.newByteChannel(path,Set.<OpenOption>of(StandardOpenOption.READ,LinkOption.NOFOLLOW_LINKS))){
                var buffer=ByteBuffer.wrap(bytes);int empty=0;
                while(buffer.hasRemaining()){int count=channel.read(buffer);if(count<0 || (count==0 && ++empty>64))throw new IOException();if(count>0)empty=0;}
                if(channel.read(ByteBuffer.allocate(1))!=-1)throw new IOException();
            }
            var after=file(path);root();
            if(!Objects.equals(before.fileKey(),after.fileKey()) || !before.creationTime().equals(after.creationTime()) || before.size()!=after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime())
                || !MessageDigest.isEqual(HexFormat.of().parseHex(expected.sha256()),MessageDigest.getInstance("SHA-256").digest(bytes)))throw new IOException();
            return new Content(bytes);
        }catch(Exception unavailable){throw new Unavailable();}finally{if(bytes!=null)Arrays.fill(bytes,(byte)0);}
    }
    @Override public PrivateEvidenceRetention retention(){
        return retentionEnabled?this::purge:PrivateEvidenceStore.super.retention();
    }
    private synchronized PrivateEvidenceRetention.Result purge(PrivateEvidenceRetention.DueBlob due){
        try{
            if(!retentionEnabled || due==null || TransactionSynchronizationManager.isActualTransactionActive())throw new IOException();
            due.requireCurrent();Blob expected=due.expected();Instant deadline=due.notBefore();
            if(expected==null || expected.key().equals(new UUID(0,0)) || deadline==null || clock.instant().isBefore(deadline))throw new IOException();
            root();boolean pendingPurged=purgePending(due,expected,deadline);Path path=root.resolve(expected.key().toString());BasicFileAttributes before;
            try{before=file(path);}catch(NoSuchFileException absent){
                recheck(due,expected,deadline);root();
                // Only actual ENOENT means absent; permission/identity/I/O failures remain unavailable.
                try{Files.readAttributes(path,BasicFileAttributes.class,LinkOption.NOFOLLOW_LINKS);throw new IOException();}
                catch(NoSuchFileException confirmed){return pendingPurged?PrivateEvidenceRetention.Result.PURGED:PrivateEvidenceRetention.Result.ALREADY_ABSENT;}
            }
            try(var ignored=read(expected)){/* Read verifies bounded bytes, digest and file identity, then wipes its copy. */}
            recheck(due,expected,deadline);root();var after=file(path);
            if(!Objects.equals(before.fileKey(),after.fileKey()) || !before.creationTime().equals(after.creationTime())
                || before.size()!=after.size() || !before.lastModifiedTime().equals(after.lastModifiedTime()))throw new IOException();
            Files.delete(path); // exact UUID child only; no paths, glob, enumeration or recursion
            if(posix)try(var directory=FileChannel.open(root,StandardOpenOption.READ)){directory.force(true);}
            root();return PrivateEvidenceRetention.Result.PURGED;
        }catch(Exception unavailable){throw new Unavailable();}
    }
    private void recheck(PrivateEvidenceRetention.DueBlob due,Blob expected,Instant deadline)throws IOException{
        due.requireCurrent();
        if(!expected.equals(due.expected()) || !deadline.equals(due.notBefore()) || clock.instant().isBefore(deadline))throw new IOException();
    }
    @Override public String toString(){return "FileSystemPrivateEvidenceStore[redacted]";}
}
