"""Choose the inference device consistently across model families."""
import logging


def inference_device(torch):
    try:
        if torch.cuda.is_available():
            device = torch.device("cuda")
            # Check that the driver can actually initialise the CUDA context.
            torch.empty(1, device=device)
            return device
    except (RuntimeError, OSError) as exc:
        logging.warning("CUDA initialisation failed: %s", exc)
    logging.warning("CUDA unavailable, using CPU for inference")
    return torch.device("cpu")
