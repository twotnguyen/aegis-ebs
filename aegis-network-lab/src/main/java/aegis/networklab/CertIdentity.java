package aegis.networklab;

import javax.naming.NamingEnumeration;
import javax.naming.NamingException;
import javax.naming.directory.Attribute;
import javax.naming.directory.Attributes;
import javax.naming.ldap.LdapName;
import javax.naming.ldap.Rdn;
import javax.security.auth.x500.X500Principal;
import java.security.cert.X509Certificate;

/** Extract the unique CN RDN from a certificate subject (lab identity check: CN must equal serverId). */
public final class CertIdentity {
  private CertIdentity() {}

  public static String commonName(X509Certificate cert) {
    if (cert == null) return null;
    return cnFromRfc2253(cert.getSubjectX500Principal().getName(X500Principal.RFC2253));
  }

  static String cnFromRfc2253(String dn) {
    if (dn == null || dn.isBlank()) return null;
    try {
      LdapName ldapName = new LdapName(dn);
      String found = null;
      for (Rdn rdn : ldapName.getRdns()) {
        Attributes attrs = rdn.toAttributes();
        NamingEnumeration<? extends Attribute> all = attrs.getAll();
        while (all.hasMore()) {
          Attribute attr = all.next();
          if ("CN".equalsIgnoreCase(attr.getID())) {
            for (int i = 0; i < attr.size(); i++) {
              Object val = attr.get(i);
              String cn = val == null ? null : val.toString().trim();
              if (found != null) {
                throw new IllegalArgumentException("ambiguous certificate subject: multiple CN RDNs");
              }
              found = cn;
            }
          }
        }
      }
      return found;
    } catch (NamingException ex) {
      throw new IllegalArgumentException("invalid RFC 2253 distinguished name: " + ex.getMessage(), ex);
    }
  }
}
