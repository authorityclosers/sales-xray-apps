"""Keep the company build's merged capabilities explicit, including library additions."""
import sys
import xml.etree.ElementTree as ET

NAME = '{http://schemas.android.com/apk/res/android}name'
PERMISSIONS = {'android.permission.' + item for item in (
    'INTERNET READ_CALL_LOG POST_NOTIFICATIONS VIBRATE WAKE_LOCK ACCESS_NETWORK_STATE RECEIVE_BOOT_COMPLETED'
).split()} | {'com.google.android.c2dm.permission.RECEIVE'}
SERVICES = set("""
com.authorityclosers.salesxray.AfterCallJob
com.authorityclosers.salesxray.LeadAlertService
androidx.credentials.playservices.CredentialProviderMetadataHolder
androidx.work.impl.background.systemjob.SystemJobService
com.google.firebase.messaging.FirebaseMessagingService
com.google.firebase.components.ComponentDiscoveryService
com.google.android.gms.auth.api.signin.RevocationBoundService
com.google.firebase.sessions.SessionLifecycleService
com.google.android.datatransport.runtime.backends.TransportBackendDiscovery
com.google.android.datatransport.runtime.scheduling.jobscheduling.JobInfoSchedulerService
""".split())


def verify(root):
    allowed = PERMISSIONS | {root.attrib['package'] + '.DYNAMIC_RECEIVER_NOT_EXPORTED_PERMISSION'}
    permissions = {node.attrib[NAME] for node in root if node.tag.startswith('uses-permission')}
    services = {node.attrib[NAME] for node in root.findall('application/service')}
    queries = {node.get(NAME) for node in root.findall('queries/intent/action')}
    for kind, values in [('Permissions', permissions), ('Services', services), ('Queries', queries)]:
        print(kind, *sorted(values), sep='\n  ')
    assert permissions <= allowed and 'android.permission.READ_CALL_LOG' in permissions, permissions - allowed
    assert services <= SERVICES, services - SERVICES
    assert queries <= {'android.intent.action.VIEW', 'android.support.customtabs.action.CustomTabsService'}
    assert all(node.tag == 'intent' for group in root.findall('queries') for node in group)
    for item in root.find('application'):
        name = item.get(NAME, '')
        assert not name.startswith('com.facebook.') and not name.endswith(
            ('CaptureUndoReceiver', 'CaptureAgainReceiver', 'SimulateCallReceiver')), name


if __name__ == '__main__':
    verify(ET.parse(sys.argv[1]).getroot())
