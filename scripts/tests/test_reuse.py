from pathlib import Path
import sys
import unittest
sys.path.insert(0,str(Path(__file__).resolve().parents[1]))
from release_distribution import Budget,DeliveryError,REPO
from reuse_test_artifact import validate_origin
from promote_release import verify_run

class RecoveryTests(unittest.TestCase):
    def setUp(self):
        self.run=dict(event='workflow_dispatch',status='completed',conclusion='failure',path='.github/workflows/release.yml',repository={'full_name':REPO},head_repository={'full_name':REPO})
    def test_failed_mirror_can_reuse_successful_build(self): validate_origin(self.run,[dict(name='build',conclusion='success')])
    def test_failed_or_skipped_build_cannot_reuse(self):
        for status in ['failure','skipped','cancelled']:
            with self.assertRaises(DeliveryError): validate_origin(self.run,[dict(name='build',conclusion=status)])
    def test_fork_or_non_test_origin_is_rejected(self):
        for edit in [dict(head_repository={'full_name':'other/repo'}),dict(path='other.yml'),dict(status='in_progress')]:
            with self.assertRaises(DeliveryError): validate_origin(dict(self.run,**edit),[dict(name='build',conclusion='success')])
    def test_completed_repaired_delivery_retains_original_build_binding(self):
        run=dict(self.run,conclusion='success',head_sha='c'*40,id=456)
        receipt=dict(sourceSha='b'*40,buildId='123',deliverySourceSha='c'*40,deliveryRunId='456',tests=dict(tests=1,failures=0,errors=0))
        verify_run(run,receipt)
        with self.assertRaises(DeliveryError): verify_run(dict(run,id=789),receipt)
