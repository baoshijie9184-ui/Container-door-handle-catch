"""Device selection only. End-to-end inference runs in real-detection."""
from unittest.mock import Mock

from python.worker.inference_device import inference_device


def test_gpu_has_priority():
    torch = Mock()
    torch.cuda.is_available.return_value = True
    assert inference_device(torch) is torch.device.return_value
    torch.device.assert_called_once_with("cuda")
    torch.empty.assert_called_once_with(1, device=torch.device.return_value)


def test_cpu_without_driver():
    torch = Mock()
    torch.cuda.is_available.return_value = False
    inference_device(torch)
    torch.device.assert_called_once_with("cpu")
    torch.empty.assert_not_called()


def test_driver_probe_error():
    torch = Mock()
    torch.cuda.is_available.side_effect = OSError()
    inference_device(torch)
    torch.device.assert_called_once_with("cpu")


def test_cuda_context_error():
    torch = Mock()
    torch.empty.side_effect = RuntimeError()
    inference_device(torch)
    assert [call.args[0] for call in torch.device.call_args_list] == ["cuda", "cpu"]
