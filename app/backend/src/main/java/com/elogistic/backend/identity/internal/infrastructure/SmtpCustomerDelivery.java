package com.elogistic.backend.identity.internal.infrastructure;

import com.elogistic.backend.identity.internal.application.port.CustomerDeliveryTransport;
import com.elogistic.backend.identity.internal.application.port.IamInvitationEnvelope;
import com.elogistic.backend.identity.internal.domain.*;
import jakarta.mail.*;
import jakarta.mail.internet.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.security.KeyStore;
import javax.net.ssl.*;
import java.util.*;
import java.util.logging.*;
import org.eclipse.angus.mail.smtp.*;
import org.springframework.mail.*;
import org.springframework.mail.javamail.JavaMailSenderImpl;

/** Explicit configured JavaMailSender transport. No default credentials, raw wire logging or TLS fallback. */
public final class SmtpCustomerDelivery implements CustomerDeliveryTransport, com.elogistic.backend.platform.api.MerchantNoticeMail {
    public enum Mode {STARTTLS,IMPLICIT_TLS,TEST_LOOPBACK,LOCAL_REAL_SMTP}
    public record Settings(String host,int port,Mode mode,String username,String password,String sender,Set<String> approvedSenderDomains,String portalOrigin,boolean sandbox){
        public Settings{
            if(host==null || !host.matches("[A-Za-z0-9.:-]{1,253}") || port<1 || port>65535 || mode==null
                || approvedSenderDomains==null || approvedSenderDomains.isEmpty())throw configuration();
            new CustomerEmail(sender);approvedSenderDomains=Set.copyOf(approvedSenderDomains);
            String domain=sender.substring(sender.lastIndexOf('@')+1);
            if(!approvedSenderDomains.contains(domain))throw configuration();
            if(mode==Mode.TEST_LOOPBACK){if(!sandbox || !Set.of("127.0.0.1","::1").contains(host) || username!=null || password!=null)throw configuration();}
            else if(username==null || username.isBlank() || password==null || password.isEmpty())throw configuration();
            if(mode==Mode.LOCAL_REAL_SMTP && (!sandbox || !"smtp.gmail.com".equals(host) || port!=587 || !username.equalsIgnoreCase(sender)))throw configuration();
            try{var uri=java.net.URI.create(portalOrigin);if(!"https".equals(uri.getScheme()) || uri.getHost()==null || uri.getRawUserInfo()!=null
                || uri.getRawQuery()!=null || uri.getRawFragment()!=null || !(uri.getRawPath()==null || uri.getRawPath().isEmpty()))throw configuration();}
            catch(Exception invalid){throw configuration();}
        }
        @Override public String toString(){return "CustomerSmtpSettings[redacted]";}
    }
    private final Settings settings;private final Clock clock;private final SSLSocketFactory tls;
    public SmtpCustomerDelivery(Settings settings,Clock clock){this(settings,clock,null);}
    public SmtpCustomerDelivery(Settings settings,Clock clock,KeyStore approvedTrustRoots){
        this.settings=Objects.requireNonNull(settings);this.clock=Objects.requireNonNull(clock);
        try{var trust=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());trust.init(approvedTrustRoots);
            SSLContext context=SSLContext.getInstance("TLS");context.init(null,trust.getTrustManagers(),null);tls=context.getSocketFactory();}
        catch(Exception invalid){throw configuration();}
    }
    private static IllegalArgumentException configuration(){return new IllegalArgumentException("CUSTOMER_SMTP_CONFIGURATION_INVALID");}
    private boolean testTransport(){return settings.mode()==Mode.TEST_LOOPBACK;}
    private CustomerDeliveryTransport.Outcome outcome(CustomerDeliveryTransport.Kind kind){return new CustomerDeliveryTransport.Outcome(kind,null,testTransport());}
    private static boolean wireLoggingEnabled(){
        return Logger.getLogger("org.eclipse.angus.mail.smtp.protocol").isLoggable(Level.FINEST)
            || Logger.getLogger("jakarta.mail").isLoggable(Level.FINEST);
    }
    private static CustomerDeliveryTransport.Kind failureKind(Throwable failure){
        var pending=new ArrayDeque<Throwable>();var seen=Collections.newSetFromMap(new IdentityHashMap<Throwable,Boolean>());pending.add(failure);
        for(int examined=0;!pending.isEmpty() && examined<32;examined++){
            Throwable current=pending.removeFirst();if(!seen.add(current))continue;
            int code=current instanceof SMTPSendFailedException smtp?smtp.getReturnCode():current instanceof SMTPAddressFailedException address?address.getReturnCode():0;
            if(code>=500)return CustomerDeliveryTransport.Kind.PERMANENT_FAILURE;if(code>=400)return CustomerDeliveryTransport.Kind.TRANSIENT_FAILURE;
            if(current instanceof java.net.SocketTimeoutException || current instanceof java.net.ConnectException)return CustomerDeliveryTransport.Kind.TRANSIENT_FAILURE;
            if(current instanceof MailSendException mail)for(Exception nested:mail.getMessageExceptions())if(nested!=null)pending.add(nested);
            if(current instanceof MessagingException mail && mail.getNextException()!=null)pending.add(mail.getNextException());
            if(current.getCause()!=null)pending.add(current.getCause());
        }
        return CustomerDeliveryTransport.Kind.BLOCKED;
    }
    @Override public CustomerDeliveryTransport.Outcome send(CustomerDeliveryTransport.Message intent){
        // A process configured to trace protocol bodies cannot handle customer secrets.
        if(wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=null;
        try{
            intent.proof().requireAvailable(clock.instant());token=intent.token();
            if(intent.proof().emailOtp()){
                if(token.length!=43)return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
                for(int index=0;index<6;index++)if(token[index]<'0' || token[index]>'9')return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
            }else{
                byte[] decoded=Base64.getUrlDecoder().decode(token);
                try{if(decoded.length!=32 || !Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
                finally{Arrays.fill(decoded,(byte)0);}
            }
            final byte[] mailToken=token;
            return sendPrepared(intent.id(),intent.destination(),message->{
            boolean membership=intent.proof().purpose()==CustomerProof.Purpose.MERCHANT_MEMBERSHIP;
            boolean recovery=intent.proof().purpose()==CustomerProof.Purpose.CUSTOMER_RECOVERY;
            message.setSubject(recovery?"movapost. - Xác minh khôi phục mật khẩu":"movapost. - Xác minh địa chỉ email","UTF-8");message.setSentDate(Date.from(clock.instant()));
            String path=switch(intent.proof().purpose()){
                case CUSTOMER_ENROLLMENT->"/verify-email";case CUSTOMER_RECOVERY->"/recover/confirm";case MERCHANT_MEMBERSHIP->"/organization-invitations/"+intent.proof().subjectId();
                case SECURITY_EMAIL_CHANGE->"/personal/security";case BUSINESS_CONTACT->"/personal/profile";case LEGACY_CUSTOMER_LINK->"/personal/security/link-customer";
                default->throw configuration();
            };
            String link=settings.portalOrigin()+path+"#proofId="+intent.proof().id()
                +(intent.proof().emailOtp()?"&expiresAt="+intent.proof().expiresAt():"&proof="+new String(mailToken,StandardCharsets.US_ASCII));
            if(membership)link=settings.portalOrigin()+path+"#proof="+new String(mailToken,StandardCharsets.US_ASCII);
            boolean businessContact=intent.proof().purpose()==CustomerProof.Purpose.BUSINESS_CONTACT;
            if(businessContact){
                if(intent.applicationBinding()==null)throw configuration();
                link=settings.portalOrigin()+path+"#applicationId="+intent.applicationBinding()+"&proofId="+intent.proof().id()+"&proof="+new String(mailToken,StandardCharsets.US_ASCII);
            }
            boolean otp=intent.proof().emailOtp();
            String code=otp?new String(mailToken,0,6,StandardCharsets.US_ASCII):"";
            String title=recovery?"Xác minh khôi phục mật khẩu":"Xác minh địa chỉ email của bạn";
            String instruction=recovery?"Vui lòng nhập mã xác minh sau vào màn hình khôi phục để đặt mật khẩu mới.":"Vui lòng nhập mã xác minh sau vào màn hình đăng ký để kích hoạt tài khoản.";
            String content=otp
                ?"movapost.\n"+title+"\n\n"+(recovery?"":"Chào mừng bạn đến với movapost.\n\n")+instruction+"\n\n"+code+"\nMã có hiệu lực trong 2 phút.\n\nNếu bạn không thực hiện yêu cầu này, hãy bỏ qua email.\n\nmovapost. — Gửi niềm tin, nối hành trình."
                :"movapost.\n"+title+"\n\nMở liên kết sau để tiếp tục:\n"+link+"\nNếu bạn không thực hiện yêu cầu này, hãy bỏ qua email.";
            if(membership){message.setSubject("ArgoPost - Lời mời tham gia doanh nghiệp","UTF-8");content="ArgoPost\nLời mời tham gia doanh nghiệp\n\nBạn được mời tham gia một doanh nghiệp trên ArgoPost. Mở lời mời và xác nhận bằng tài khoản đã xác minh chính địa chỉ email nhận thư này. Nếu chưa có tài khoản, hãy đăng ký và xác minh email trước.\n\n"+link+"\n\nLời mời có hiệu lực trong72 giờ và chỉ dùng một lần. Không chia sẻ liên kết này. Nếu không mong đợi lời mời, bạn có thể từ chối hoặc bỏ qua.\n\nArgoPost — Gửi niềm tin, nối hành trình.";}
            if(businessContact){
                message.setSubject("ArgoPost - Xác minh liên hệ doanh nghiệp","UTF-8");
                content="ArgoPost\nXác minh liên hệ doanh nghiệp\n\nMở liên kết sau để xác minh địa chỉ email liên hệ cho hồ sơ doanh nghiệp của bạn:\n\n"+link+"\n\nLiên kết có hiệu lực trong 15 phút, chỉ sử dụng một lần. Không chia sẻ liên kết. Nếu bạn không yêu cầu xác minh, hãy bỏ qua email.\n\nArgoPost — Gửi niềm tin, nối hành trình.";
            }
            if(otp){
                var plain=new MimeBodyPart();plain.setText(content,"UTF-8");
                var html=new MimeBodyPart();html.setContent("<!doctype html><html lang=\"vi\"><body style=\"margin:0;background:#f4f6fa;font-family:Arial,sans-serif;color:#192d4b\"><table role=\"presentation\" style=\"max-width:560px;width:100%;margin:32px auto;background:#fff;border-radius:12px\"><tr><td style=\"padding:32px\"><div style=\"font-size:28px;font-weight:800;letter-spacing:-1px\"><span style=\"color:#1955a6\">mova</span><span style=\"color:#ef751b\">post.</span></div><h1 style=\"font-size:21px;margin:28px 0 16px\">"+title+"</h1>"+(recovery?"":"<p>Chào mừng bạn đến với movapost.</p>")+"<p style=\"line-height:1.7\">"+instruction+"</p><div style=\"background:#fff5eb;border-radius:8px;text-align:center;padding:22px;margin:24px 0\"><strong style=\"font-size:34px;letter-spacing:8px;color:#192d4b\">"+code+"</strong><p style=\"font-size:13px;color:#67748a;margin:12px 0 0\">Có hiệu lực trong 2 phút</p></div><p style=\"font-size:14px;line-height:1.7\">Nếu bạn không thực hiện yêu cầu này, hãy bỏ qua email.</p><p style=\"border-top:1px solid #e9edf3;padding-top:22px;font-size:12px;color:#67748a\">movapost. — Gửi niềm tin, nối hành trình.</p></td></tr></table></body></html>","text/html; charset=UTF-8");
                var alternatives=new MimeMultipart("alternative");alternatives.addBodyPart(plain);alternatives.addBodyPart(html);message.setContent(alternatives);
            }else message.setText(content,"UTF-8");
            });
        }catch(RuntimeException blocked){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{if(token!=null)Arrays.fill(token,(byte)0);}
    }
    /** Business status only; no Identity proof or caller-provided body is accepted. */
    @Override public com.elogistic.backend.platform.api.MerchantNoticeMail.Outcome send(com.elogistic.backend.platform.api.MerchantNoticeMail.Message intent){
        CustomerDeliveryTransport.Outcome result;
        try{
            if(intent==null)throw configuration();new CustomerEmail(intent.destination());
            String title=switch(intent.template()){
                case REQUEST_INFORMATION->"H\u1ed3 s\u01a1 c\u1ea7n b\u1ed5 sung th\u00f4ng tin";
                case REJECTED->"K\u1ebft qu\u1ea3 xem x\u00e9t h\u1ed3 s\u01a1";
                case APPROVED->"H\u1ed3 s\u01a1 doanh nghi\u1ec7p \u0111\u00e3 \u0111\u01b0\u1ee3c duy\u1ec7t";
                case WITHDRAWN->"H\u1ed3 s\u01a1 doanh nghi\u1ec7p \u0111\u00e3 r\u00fat";
            };
            String link=settings.portalOrigin()+"/personal/applications/"+intent.applicationId();
            result=sendPrepared(intent.id(),intent.destination(),message->{
                message.setSubject("ArgoPost - "+title,"UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText("ArgoPost\n"+title+"\n\nVui l\u00f2ng \u0111\u0103ng nh\u1eadp \u0111\u1ec3 xem th\u00f4ng tin h\u1ed3 s\u01a1 v\u00e0 b\u01b0\u1edbc ti\u1ebfp theo:\n"+link+"\n\nTh\u00f4ng b\u00e1o n\u00e0y kh\u00f4ng thay th\u1ebf n\u1ed9i dung quy\u1ebft \u0111\u1ecbnh trong t\u00e0i kho\u1ea3n.\nArgoPost - G\u1eedi ni\u1ec1m tin, n\u1ed1i h\u00e0nh tr\u00ecnh.","UTF-8");
            });
        }catch(RuntimeException invalid){result=outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        return new com.elogistic.backend.platform.api.MerchantNoticeMail.Outcome(com.elogistic.backend.platform.api.MerchantNoticeMail.Kind.valueOf(result.kind().name()),result.reference(),result.sandbox());
    }
    @FunctionalInterface private interface MailContent {void apply(MimeMessage message)throws MessagingException;}
    private CustomerDeliveryTransport.Outcome sendPrepared(UUID id,String destination,MailContent content){
        if(wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        try{
            Properties properties=new Properties();
            properties.setProperty("mail.smtp.connectiontimeout","3000");properties.setProperty("mail.smtp.timeout","3000");properties.setProperty("mail.smtp.writetimeout","3000");
            properties.setProperty("mail.smtp.ssl.checkserveridentity","true");properties.setProperty("mail.smtp.ssl.protocols","TLSv1.3 TLSv1.2");
            properties.put("mail.smtp.ssl.socketFactory",tls);properties.setProperty("mail.smtp.ssl.socketFactory.fallback","false");
            properties.setProperty("mail.smtp.auth",Boolean.toString(settings.mode()!=Mode.TEST_LOOPBACK));properties.setProperty("mail.smtp.auth.mechanisms","LOGIN PLAIN");
            boolean starttls=settings.mode()==Mode.STARTTLS || settings.mode()==Mode.LOCAL_REAL_SMTP;
            properties.setProperty("mail.smtp.starttls.enable",Boolean.toString(starttls));properties.setProperty("mail.smtp.starttls.required",Boolean.toString(starttls));
            properties.setProperty("mail.smtp.ssl.enable",Boolean.toString(settings.mode()==Mode.IMPLICIT_TLS));properties.setProperty("mail.smtp.sendpartial","false");
            properties.setProperty("mail.smtp.localhost","customer-delivery.invalid");properties.setProperty("mail.debug","false");properties.setProperty("mail.debug.auth","false");properties.setProperty("mail.debug.auth.username","false");properties.setProperty("mail.debug.auth.password","false");
            var sender=new JavaMailSenderImpl();sender.setHost(settings.host());sender.setPort(settings.port());
            if(settings.mode()!=Mode.TEST_LOOPBACK){sender.setUsername(settings.username());sender.setPassword(settings.password());}
            sender.setJavaMailProperties(properties);
            Session session=sender.getSession();session.setDebug(false);session.setDebugOut(new PrintStream(OutputStream.nullOutputStream()));
            String domain=settings.sender().substring(settings.sender().lastIndexOf('@')+1),messageId="<"+id+"@"+domain+">";
            MimeMessage message=new MimeMessage(session){@Override protected void updateMessageID()throws MessagingException{setHeader("Message-ID",messageId);}};
            message.setFrom(new InternetAddress(settings.sender(),true));message.setRecipient(jakarta.mail.Message.RecipientType.TO,new InternetAddress(destination,true));
            content.apply(message);message.saveChanges();sender.send(message);
            return new CustomerDeliveryTransport.Outcome(CustomerDeliveryTransport.Kind.ACCEPTED_BY_PROVIDER,(testTransport()?"TEST:":"SMTP:")+id,testTransport());
        }catch(MailAuthenticationException blocked){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        catch(MailException failed){return outcome(failureKind(failed));}
        catch(MessagingException | RuntimeException blocked){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
    }
    /** Same configured JavaMailSender/TLS policy and bounded outcomes, fixed Staff invitation purpose. */
    public CustomerDeliveryTransport.Outcome sendStaffInvitation(JdbcInvitationOutbox.Delivery delivery){return sendStaffInvitation(delivery,false);}
    public CustomerDeliveryTransport.Outcome sendOperationsInvitation(JdbcInvitationOutbox.Delivery delivery){return sendStaffInvitation(delivery,true);}
    private CustomerDeliveryTransport.Outcome sendStaffInvitation(JdbcInvitationOutbox.Delivery delivery,boolean operations){
        if(delivery==null||delivery.purpose()!=ActionProof.Purpose.STAFF_INV||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=delivery.token().clone();
        try{
            byte[] decoded=Base64.getUrlDecoder().decode(token);
            try{if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
            finally{Arrays.fill(decoded,(byte)0);}
            new CustomerEmail(delivery.destination());
            String link=settings.portalOrigin()+(operations?"/ops/activate#proofId=":"/staff/activate#proofId=")+delivery.proofId()+"&token="+new String(token,StandardCharsets.US_ASCII);
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject(operations?"ArgoPost — Kích hoạt tài khoản vận hành":"ArgoPost — Kích hoạt tài khoản CSKH","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText(operations?"ArgoPost\nKích hoạt tài khoản vận hành\n\nXác minh email và đặt mật khẩu tại liên kết dưới đây:\n\n"+link+"\n\nLiên kết có hiệu lực trong 24 giờ, chỉ sử dụng một lần. Không chia sẻ liên kết. Nếu không yêu cầu tài khoản này, hãy bỏ qua email.":"ArgoPost\nKích hoạt tài khoản CSKH\n\nBạn được mời sử dụng không gian CSKH ArgoPost. Mở liên kết dưới đây để xác minh email và đặt mật khẩu:\n\n"+link+"\n\nLiên kết có hiệu lực trong 24 giờ, chỉ sử dụng một lần. Không chia sẻ liên kết. Nếu không mong đợi lời mời, hãy bỏ qua email.\n\nArgoPost — Gửi niềm tin, nối hành trình.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{Arrays.fill(token,(byte)0);}
    }
    /** Native activation uses a locator/secret envelope, never a browser cookie or orphan portal URL. */
    public CustomerDeliveryTransport.Outcome sendCourierInvitation(JdbcInvitationOutbox.Delivery delivery){
        return sendCourierProof(delivery,false);
    }
    public CustomerDeliveryTransport.Outcome sendCourierRecovery(JdbcInvitationOutbox.Delivery delivery){return sendCourierProof(delivery,true);}
    private CustomerDeliveryTransport.Outcome sendCourierProof(JdbcInvitationOutbox.Delivery delivery,boolean recovery){
        if(delivery==null||delivery.purpose()!=(recovery?ActionProof.Purpose.RECOVERY:ActionProof.Purpose.STAFF_INV)||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=delivery.token().clone();
        try{
            new CustomerEmail(delivery.destination());
            String envelope=com.elogistic.backend.identity.internal.application.port.CourierProofEnvelope.format(delivery.proofId(),token);
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject(recovery?"ArgoPost — Khôi phục mật khẩu Courier (LOCAL/TEST)":"ArgoPost — Kích hoạt tài khoản Courier (LOCAL/TEST)","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText((recovery?"Đặt lại mật khẩu bằng ứng dụng Courier LOCAL/TEST được cấu hình.":"Xác minh email và đặt mật khẩu bằng ứng dụng Courier LOCAL/TEST được cấu hình.")+"\n\nToken: "+envelope+"\n\nMã có hiệu lực "+(recovery?"15 phút":"24 giờ")+", chỉ dùng một lần. Không chia sẻ mã. Nếu không yêu cầu thao tác này, hãy bỏ qua email này.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{Arrays.fill(token,(byte)0);}
    }
    /** Private proof for the configured LOCAL/TEST Pricing API client. */
    public CustomerDeliveryTransport.Outcome sendPricingInvitation(JdbcInvitationOutbox.Delivery delivery){
        if(delivery==null||delivery.purpose()!=ActionProof.Purpose.STAFF_INV||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=delivery.token().clone();
        try{
            byte[] decoded=Base64.getUrlDecoder().decode(token);
            try{if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
            finally{Arrays.fill(decoded,(byte)0);}
            new CustomerEmail(delivery.destination());
            String proof="proofId="+delivery.proofId()+"\ntoken="+new String(token,StandardCharsets.US_ASCII);
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject("ArgoPost — Pricing invitation (LOCAL/TEST)","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText("Activate using your configured LOCAL/TEST Pricing client. Verify this email and choose your password.\n\n"+proof+"\n\nThis proof expires after 24 hours. Do not share it. Ignore an unexpected invitation.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{Arrays.fill(token,(byte)0);}
    }
    /** Same protected Staff proof and configured sandbox transport, fixed Finance purpose. */
    public CustomerDeliveryTransport.Outcome sendFinanceInvitation(JdbcInvitationOutbox.Delivery delivery){
        if(delivery==null||delivery.purpose()!=ActionProof.Purpose.STAFF_INV||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=delivery.token().clone();
        try{
            byte[] decoded=Base64.getUrlDecoder().decode(token);
            try{if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
            finally{Arrays.fill(decoded,(byte)0);}
            new CustomerEmail(delivery.destination());
            String link=settings.portalOrigin()+"/finance/charges/activate#proofId="+delivery.proofId()+"&token="+new String(token,StandardCharsets.US_ASCII);
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject("ArgoPost — Finance invitation (LOCAL/TEST)","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText("Open your LOCAL/TEST Finance invitation to verify this email and choose your password.\n\n"+link+"\n\nThis proof expires after 24 hours. Do not share it. Ignore an unexpected invitation.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{Arrays.fill(token,(byte)0);}
    }
    /** AON protected format1 invitation. Generated login appears only in this private email. */
    public CustomerDeliveryTransport.Outcome sendAdminInvitation(JdbcInvitationOutbox.Delivery delivery){
        if(delivery==null||delivery.purpose()!=ActionProof.Purpose.INVITATION||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        byte[] token=null;
        try{
            String username=delivery.loginUsername();
            if(!username.matches("(?:admin|root)_[a-f0-9]{32}"))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
            token=delivery.token().clone();byte[] decoded=Base64.getUrlDecoder().decode(token);
            try{if(decoded.length!=32||!Arrays.equals(token,Base64.getUrlEncoder().withoutPadding().encode(decoded)))return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
            finally{Arrays.fill(decoded,(byte)0);}
            new CustomerEmail(delivery.destination());
            String link=settings.portalOrigin()+"/admin/activate#proofId="+delivery.proofId()+"&token="+new String(token,StandardCharsets.US_ASCII);
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject("ArgoPost — Xác minh tài khoản quản trị","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText("ArgoPost\nXác minh tài khoản quản trị\n\nBạn được mời sử dụng tài khoản quản trị ArgoPost. Mở liên kết dưới đây để xác minh email và đặt mật khẩu:\n\n"+link+"\n\nTên đăng nhập: "+username+"\n\nLiên kết có hiệu lực trong 24 giờ, chỉ sử dụng một lần. Không chia sẻ liên kết này. Nếu không mong đợi lời mời, hãy bỏ qua email.\n\nArgoPost — Logistics without limits.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
        finally{if(token!=null)Arrays.fill(token,(byte)0);}
    }
    /** Ordinary same-realm IAM partition only. The outbox worker owns eligibility and the lease. */
    public CustomerDeliveryTransport.Outcome sendIamInvitation(JdbcInvitationOutbox.Delivery delivery){
        if(delivery==null||delivery.purpose()!=ActionProof.Purpose.INVITATION||wireLoggingEnabled())return outcome(CustomerDeliveryTransport.Kind.BLOCKED);
        try{
            String link=settings.portalOrigin()+"/admin/iam/activate#token="+IamInvitationEnvelope.format(delivery.proofId(),delivery.token());
            new CustomerEmail(delivery.destination());
            return sendPrepared(delivery.messageId(),delivery.destination(),message->{
                message.setSubject("ArgoPost — Kích hoạt tài khoản IAM","UTF-8");message.setSentDate(Date.from(clock.instant()));
                message.setText("ArgoPost\n\nBạn được mời sử dụng tài khoản quản trị IAM. Mở liên kết để xác minh email và đặt mật khẩu:\n\n"+link+"\n\nLiên kết có hiệu lực trong 24 giờ, chỉ sử dụng một lần. Không chia sẻ liên kết này. Nếu không mong đợi lời mời, hãy bỏ qua email.","UTF-8");
            });
        }catch(RuntimeException invalid){return outcome(CustomerDeliveryTransport.Kind.BLOCKED);}
    }
    @Override public String toString(){return "SmtpCustomerDelivery[redacted]";}
}
