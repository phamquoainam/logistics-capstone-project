package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.api.IdentityCommandFailure;
import com.elogistic.backend.identity.internal.application.port.CourierRecoveryCommands;
import com.elogistic.backend.identity.internal.domain.*;
import java.sql.Timestamp;
import java.time.Clock;
import java.time.temporal.ChronoUnit;
import java.util.*;
import javax.sql.DataSource;
import org.springframework.jdbc.core.JdbcTemplate;
import static com.elogistic.backend.identity.api.IdentityCommandFailure.Code.*;

/** Existing account/proof/password/transaction engines; only fixed Courier SQL transitions. */
public final class JdbcCourierRecovery implements CourierRecoveryCommands{
    private final JdbcIdentitySessionStore store;
    private final JdbcTemplate jdbc;
    private final InvitationProtection protection;
    private final ProtectedInvitationCredentials credentials;
    private final Clock clock;
    public JdbcCourierRecovery(DataSource source,InvitationProtection protection,Clock clock){store=new JdbcIdentitySessionStore(source,IdentitySessionStorage.COURIER);jdbc=new JdbcTemplate(source);this.protection=Objects.requireNonNull(protection);credentials=new ProtectedInvitationCredentials(protection);this.clock=Objects.requireNonNull(clock);}
    public void request(String email,UUID request){
        if(request==null)throw fail(VALIDATION_FAILED);try{new CustomerEmail(email);}catch(DomainViolation invalid){throw fail(VALIDATION_FAILED);}
        store.transaction(tx->{
            var accounts=tx.accounts();accounts.lockAdministration();var id=tx.findUsername(email);if(id.isEmpty())return null;
            var account=accounts.lockAccount(id.get()).orElseThrow(()->fail(TOKEN_INVALID_OR_EXPIRED));if(!tx.eligibleRealm(account.id()))return null;
            String exact=jdbc.queryForObject("SELECT exact_email FROM identity.local_staff_principal WHERE account_id=? AND purpose='COURIER'",String.class,account.id());if(!email.equals(exact))return null;
            var proof=ActionProof.recovery(UUID.randomUUID(),account,IdentityAccount.EmailMatch.MATCH,clock.instant().truncatedTo(ChronoUnit.MICROS));
            var context=protection.courierRecoveryContext(UUID.randomUUID(),proof,exact);
            try(var sealed=protection.issue(context)){
                byte[] hash=sealed.verifier(),nonce=sealed.nonce(),cipher=sealed.ciphertext();
                try{jdbc.query("SELECT identity.queue_courier_recovery(?,?,?,?,?,?,?,?,?,?,?)",r->{},proof.id(),context.messageId(),account.id(),context.verifierKeyId(),context.encryptionKeyId(),hash,nonce,cipher,request,Timestamp.from(proof.createdAt()),Timestamp.from(proof.expiresAt()));}
                finally{Arrays.fill(hash,(byte)0);Arrays.fill(nonce,(byte)0);Arrays.fill(cipher,(byte)0);}
            }return null;
        });
    }
    public void confirm(UUID proofId,byte[] supplied,String password,UUID request){
        if(proofId==null||supplied==null||request==null)throw fail(VALIDATION_FAILED);try{PasswordPolicy.validateNew(password);}catch(DomainViolation invalid){throw fail(VALIDATION_FAILED);}
        byte[] raw=supplied.clone();try{store.transaction(tx->{
            var accounts=tx.accounts();accounts.lockAdministration();
            var rows=jdbc.query("SELECT p.* FROM identity.action_proof p JOIN identity.local_staff_principal s ON s.account_id=p.account_id AND s.purpose='COURIER' WHERE p.id=? AND p.purpose='RECOVERY' FOR UPDATE OF p",(r,n)->{
                var consumed=r.getTimestamp("consumed_at");var revoked=r.getTimestamp("revoked_at");return new Stored(new ActionProof(proofId,r.getObject("account_id",UUID.class),ActionProof.Purpose.RECOVERY,r.getTimestamp("created_at").toInstant(),r.getTimestamp("expires_at").toInstant(),revoked!=null?ActionProof.State.REVOKED:consumed!=null?ActionProof.State.CONSUMED:ActionProof.State.AVAILABLE,revoked!=null?revoked.toInstant():consumed!=null?consumed.toInstant():null),r.getString("verifier_key_id"),r.getBytes("token_hash"));
            },proofId);
            if(rows.size()!=1)throw fail(TOKEN_INVALID_OR_EXPIRED);var stored=rows.getFirst();byte[] fingerprint=null;
            try{
                var proof=stored.proof();var account=accounts.lockAccount(proof.accountId()).orElseThrow(()->fail(TOKEN_INVALID_OR_EXPIRED));
                if(proof.state()==ActionProof.State.REVOKED||!tx.eligibleRealm(account.id()))throw fail(TOKEN_INVALID_OR_EXPIRED);
                var identity=new ActionProof(proof.id(),proof.accountId(),proof.purpose(),proof.createdAt(),proof.expiresAt(),ActionProof.State.AVAILABLE,null);
                if(!protection.matchesCourierRecovery(identity,stored.key(),raw,stored.hash(),clock.instant()))throw fail(TOKEN_INVALID_OR_EXPIRED);
                fingerprint=protection.acceptanceFingerprint(proof,stored.key(),raw,password);
                var prior=jdbc.query("SELECT request_fingerprint,result_version FROM identity.command_receipt WHERE binding_kind='PROOF' AND proof_id=? AND operation='confirmCourierRecovery' AND operation_key=?",(r,n)->new Prior(r.getBytes(1),r.getLong(2)),proofId,proofId);
                if(!prior.isEmpty()){
                    var receipt=prior.getFirst();try{if(!java.security.MessageDigest.isEqual(fingerprint,receipt.fingerprint()))throw fail(IDEMPOTENCY_CONFLICT);if(proof.state()!=ActionProof.State.CONSUMED||receipt.version()!=account.version().version())throw fail(TOKEN_INVALID_OR_EXPIRED);}finally{Arrays.fill(receipt.fingerprint(),(byte)0);}
                }else try{account.resetPassword(proof,password,account.version().version(),clock.instant());}catch(DomainViolation invalid){throw fail(TOKEN_INVALID_OR_EXPIRED);}
                jdbc.query("SELECT identity.confirm_courier_recovery(?,?,?,?)",r->{},proofId,fingerprint,credentials.hashPassword(password),request);return null;
            }finally{Arrays.fill(stored.hash(),(byte)0);if(fingerprint!=null)Arrays.fill(fingerprint,(byte)0);}
        });}finally{Arrays.fill(raw,(byte)0);}
    }
    private record Stored(ActionProof proof,String key,byte[] hash){public String toString(){return "CourierRecoveryProof[redacted]";}}
    private record Prior(byte[] fingerprint,long version){public String toString(){return "CourierRecoveryReceipt[redacted]";}}
    private static IdentityCommandFailure fail(IdentityCommandFailure.Code code){return new IdentityCommandFailure(code);}
}
